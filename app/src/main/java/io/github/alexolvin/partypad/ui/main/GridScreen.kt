package io.github.alexolvin.partypad.ui.main

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import kotlin.math.roundToInt
import kotlinx.coroutines.launch
import io.github.alexolvin.partypad.R
import io.github.alexolvin.partypad.config.AppBackground
import io.github.alexolvin.partypad.config.BackgroundChoice
import io.github.alexolvin.partypad.config.ThemeTokens
import io.github.alexolvin.partypad.domain.GridPaging
import io.github.alexolvin.partypad.domain.GridSpec
import io.github.alexolvin.partypad.domain.PlaybackUiState
import io.github.alexolvin.partypad.domain.Tile
import io.github.alexolvin.partypad.media.PhotoImporter
import io.github.alexolvin.partypad.ui.tile.TileView
import io.github.alexolvin.partypad.ui.theme.LocalPalette

/**
 * The participant grid (3.1, DS1 §1). UX4 §1.1: the Activity is portrait-locked,
 * so the grid is always the fixed L-rows × S-cols layout; only each tile's
 * *content* rotates to [angle] (3.1, D3, sensor-based with hysteresis). [tiles]
 * is the store ordered by position (0-based); the visible window is `spec.N =
 * L*S` tiles (P1 hidden-tile invariant).
 *
 * DS4 §2 (owner 2026-12-11): the grid fills the whole screen from the title bar
 * to the bottom — the old bottom panel is gone (DS4 §1–§2). The lower gap is
 * [ThemeTokens.gridBottomGapsDp]: max(nav inset, 8 dp, rounded-corner margin),
 * so no corner point of the bottom tiles leaves the screen's corner arc.
 *
 * DS4 §4: [bgKey] is the stored background key (`color:<key>` / `image:<1..5>`
 * / `disk:<name>` / `custom:#RRGGBB`); a picture background (bundled or the
 * owner's disk picture, BG2 §1) paints it edge-to-edge (Coil, downsampled to
 * the target), the title ink comes from the top-strip brightness and a soft
 * 0→35% overlay sits under the title bar row; a custom colour (BG2 §2) paints
 * a flat brush with the DS3 contrast pick as ink. A `disk:` key whose file is
 * gone falls back to the auto theme pair.
 *
 * P3 gestures (3.2): long-tap on any tile (any state) opens the editor; a short
 * tap on a tile with a usable track plays it, while a short tap on a track-less
 * or unavailable tile opens the editor. [unavailableIds] are the tiles whose
 * audio URI failed the availability check (3.8).
 *
 * The tile itself is [io.github.alexolvin.partypad.ui.tile.TileView] — the
 * single tile component shared with the editor preview (UX2 §3.2.1, gate G9).
 *
 * PGN1: [pages] is the configured page count (settings stepper, 1..5); the
 * store window is split into pages of `spec.N = L*S` tiles each, switched by
 * a whole-screen horizontal swipe ([HorizontalPager]) with a dots indicator
 * at the bottom. Page 0 shows the first `L*S` tiles, page 1 the next, and so
 * on; a single-page setup hides the indicator entirely.
 *
 * PGN2 (owner 2026-12-13): [pageNames] are the per-page display names — the
 * top-bar title shows the current page's name, or the app title («Party Pad»)
 * when the page is not renamed; a long press on the title opens the rename
 * dialog and [onPageNameSet] stores the name (an empty name resets it). The
 * names are display-only: they never count as tile data and never block a
 * page-count reduction. The dots indicator hugs the tiles' bottom edge one
 * 4 dp below them (PGN3, owner 2026-12-14), not the screen edge.
 */
@Composable
fun GridScreen(
    spec: GridSpec,
    tiles: List<Tile>,
    pages: Int,
    pageNames: List<String>,
    angle: Int,
    unavailableIds: Set<String>,
    photoImporter: PhotoImporter,
    playback: PlaybackUiState,
    bgKey: String?,
    onSettingsClick: () -> Unit,
    onTileTap: (Tile) -> Unit,
    onTileLongTap: (Tile) -> Unit,
    // PLAY1 §1: the round button over a playing tile pauses / resumes the clip.
    onPlayPause: (Tile) -> Unit,
    onPageNameSet: (Int, String) -> Unit,
) {
    val palette = LocalPalette.current
    val bg = AppBackground.fromKey(bgKey)
    val imageRes = bg.imageRes()
    // BG2 §1: the owner's disk picture — null when the background is not one
    // or its file is gone (the render then falls back to the auto pair).
    val diskFile = bg.diskFile(photoImporter)
    val (bgTop, bgBottom) = bg.colorPair(palette)
    // DS4 §4.4: the picture ink; the colour background keeps the DS3 pick.
    val pictureInk = rememberBackgroundInk(imageRes, diskFile)
    val titleInk = when {
        imageRes != null || diskFile != null ->
            pictureInk ?: MaterialTheme.colorScheme.onSurface
        bg is AppBackground.Custom -> {
            val custom = AppBackground.colorOf(bg)
            BackgroundChoice.AUTO.foreground(
                custom,
                custom,
                MaterialTheme.colorScheme.onSurface,
            )
        }
        else -> ((bg as? AppBackground.Color)?.choice ?: BackgroundChoice.AUTO).foreground(
            bgTop,
            bgBottom,
            MaterialTheme.colorScheme.onSurface,
        )
    }
    val (bottomGapDp, sideGapDp) = roundedCornerGridGaps()
    Box(
        // U1/DS1 §1.3: the screen paints the palette background itself — the
        // platform theme is a fixed dark NoActionBar host, so without this the
        // light palette would never reach the screen (window stays dark).
        modifier = Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(bgTop, bgBottom))),
    ) {
        // DS4 §4.3 + BG2 §1: the picture fills the screen (a bundled one or
        // the owner's disk picture); Coil downsamples it to the target size
        // (no full 1440×3120 decode on small screens).
        val pictureModel: Any? = imageRes ?: diskFile
        if (pictureModel != null) {
            AsyncImage(
                model = pictureModel,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
        Column(modifier = Modifier.fillMaxSize()) {
            // PGN1: the store window is split into swipable pages of L*S tiles;
            // a single-page setup is a plain grid (a one-page pager cannot swipe).
            val pageCount = GridPaging.clampPages(pages)
            val pagerState = rememberPagerState(pageCount = { pageCount })
            val pagerScope = rememberCoroutineScope()
            // A page-count reduction can leave the pager past the last page.
            LaunchedEffect(pageCount) {
                if (pagerState.currentPage >= pageCount) {
                    pagerState.scrollToPage(pageCount - 1)
                }
            }
            // PGN2: the title shows the current page's name; a long press
            // renames it in a dialog (an empty name resets to the app title).
            val currentPage = pagerState.currentPage
            val currentPageName = pageNames.getOrNull(currentPage).orEmpty()
            var renameDialog by remember { mutableStateOf(false) }
            var renameText by remember { mutableStateOf("") }
            TopBar(
                title = currentPageName.takeIf { it.isNotBlank() }
                    ?: stringResource(R.string.main_title),
                onTitleLongClick = {
                    renameText = currentPageName
                    renameDialog = true
                },
                onSettingsClick = onSettingsClick,
                foreground = titleInk,
                // DS4 §4.4: soft tint under the title row, over the picture.
                overlayInk = if (imageRes != null || diskFile != null) pictureInk else null,
            )
            // PGN3 (owner 2026-12-14): the dot row hugs the tiles — one
            // gridPageDotsBottomDp below the tiles' bottom edge, and the same
            // gap keeps it off the screen edge; the reserve lifts the tiles
            // only when the bottom gap cannot hold the row plus both gaps.
            val dotGapDp = ThemeTokens.gridPageDotsBottomDp.value
            val dotsRowDp = ThemeTokens.gridPageDotSizeDp.value + dotGapDp
            val dotsReserveDp =
                if (pageCount > 1) (dotsRowDp + dotGapDp - bottomGapDp).coerceAtLeast(0f) else 0f
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                HorizontalPager(
                    state = pagerState,
                    modifier = Modifier.fillMaxSize(),
                ) { page ->
                    Grid(
                        spec, GridPaging.pageTiles(tiles, spec, pages, page), angle, unavailableIds,
                        photoImporter, playback, onTileTap, onTileLongTap, onPlayPause,
                        bottomGapDp = bottomGapDp + dotsReserveDp,
                        sideGapDp = sideGapDp,
                        positionOffset = page * spec.N,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                if (pageCount > 1) {
                    PageDots(
                        pageCount = pageCount,
                        currentPage = pagerState.currentPage,
                        onDotClick = { page ->
                            pagerScope.launch { pagerState.animateScrollToPage(page) }
                        },
                        foreground = titleInk,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(
                                bottom = (bottomGapDp + dotsReserveDp - dotsRowDp)
                                    .coerceAtLeast(dotGapDp)
                                    .dp,
                            ),
                    )
                }
            }
            if (renameDialog) {
                AlertDialog(
                    onDismissRequest = { renameDialog = false },
                    title = { Text(stringResource(R.string.page_name_dialog_title)) },
                    text = {
                        OutlinedTextField(
                            value = renameText,
                            onValueChange = { renameText = it },
                            placeholder = { Text(stringResource(R.string.main_title)) },
                            singleLine = true,
                            modifier = Modifier.testTag("page_rename_field"),
                        )
                    },
                    confirmButton = {
                        TextButton(
                            modifier = Modifier.testTag("page_rename_ok"),
                            onClick = {
                                onPageNameSet(currentPage, renameText)
                                renameDialog = false
                            },
                        ) { Text(stringResource(R.string.page_name_save)) }
                    },
                    dismissButton = {
                        TextButton(onClick = { renameDialog = false }) {
                            Text(stringResource(R.string.page_name_cancel))
                        }
                    },
                )
            }
        }
    }
}

/**
 * PGN1: the bottom page indicator — one dot per page, the active one at full
 * ink and the rest at [ThemeTokens.gridPageDotInactiveAlpha]; a dot tap jumps
 * straight to its page. Drawn over the grid inside its reserved bottom gap.
 */
@Composable
private fun PageDots(
    pageCount: Int,
    currentPage: Int,
    onDotClick: (Int) -> Unit,
    foreground: Color,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.testTag("page_dots"),
        horizontalArrangement = Arrangement.spacedBy(ThemeTokens.gridPageDotGapDp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        for (page in 0 until pageCount) {
            val active = page == currentPage
            Box(
                modifier = Modifier
                    .testTag("page_dot_$page")
                    .size(ThemeTokens.gridPageDotSizeDp)
                    .clip(CircleShape)
                    .background(
                        if (active) foreground
                        else foreground.copy(alpha = ThemeTokens.gridPageDotInactiveAlpha),
                    )
                    .clickable { onDotClick(page) },
            )
        }
    }
}

/**
 * DS1 §1.1: «Party Pad» (bold, ~32 sp) left, «≡» menu right — the menu opens
 * the existing settings screen (the gear is removed). The tag stays
 * `btn_settings`: the e2e selectors and the gear-lane geometry test key off it.
 * DS4 §4.4: [overlayInk] (image background only) tints the row with a 0→35%
 * vertical gradient in the ink's counterpart colour.
 *
 * PGN2: [title] is the current page's name (or the app title when the page is
 * not renamed); a long press on it fires [onTitleLongClick] — the rename
 * dialog lives in [GridScreen].
 */
@Composable
private fun TopBar(
    title: String,
    onTitleLongClick: () -> Unit,
    onSettingsClick: () -> Unit,
    foreground: Color,
    overlayInk: Color?,
) {
    // DS2 §2.1 fixed a 56 dp row; owner 2026-12-14: 48 dp — the tiles hug the
    // title closer (ThemeTokens.topBarRowDp).
    val overlay = overlayInk?.let {
        val tint = if (it == Color.White) Color.Black else Color.White
        Brush.verticalGradient(
            listOf(tint.copy(alpha = ThemeTokens.gridOverlayTopAlpha), tint.copy(alpha = 0f)),
        )
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (overlay != null) Modifier.background(overlay) else Modifier)
            .statusBarsPadding()
            .height(ThemeTokens.topBarRowDp)
            .padding(
                start = ThemeTokens.gridMarginDp,
                end = ThemeTokens.gridMarginDp,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            // DS3 §2.4: the ink contrast-picked against the chosen background.
            color = foreground,
            fontSize = ThemeTokens.topBarTitleSp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier
                .testTag("page_title")
                .pointerInput(Unit) { detectTapGestures(onLongPress = { onTitleLongClick() }) }
                .weight(1f),
        )
        Box(
            modifier = Modifier
                .testTag("btn_settings")
                .size(ThemeTokens.iconButtonTouchDp)
                .clickable(onClick = onSettingsClick),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Filled.Menu,
                contentDescription = stringResource(R.string.settings_title),
                tint = foreground,
                modifier = Modifier.size(ThemeTokens.topBarMenuIconDp),
            )
        }
    }
}

/**
 * One page of the grid: the L×S cells over [tiles] — a page window from
 * [GridPaging.pageTiles] (PGN1), whose local index 0..N-1 maps to the store
 * position [positionOffset] + index (the badge and the test tags keep the
 * whole-store tile number).
 */
@Composable
private fun Grid(
    spec: GridSpec,
    tiles: List<Tile>,
    angle: Int,
    unavailableIds: Set<String>,
    photoImporter: PhotoImporter,
    playback: PlaybackUiState,
    onTileTap: (Tile) -> Unit,
    onTileLongTap: (Tile) -> Unit,
    onPlayPause: (Tile) -> Unit,
    bottomGapDp: Float,
    sideGapDp: Float,
    // Gate G7 (ModifierParameter): the modifier must be the first optional
    // parameter — the whole-store offset is required at every call site.
    positionOffset: Int,
    modifier: Modifier = Modifier,
) {
    // DS2 §2.4: the playing-tile glow is its own layer under the tiles — the
    // grid cells are not clipped, so the halo may run under the neighbours.
    val playingIndex = tiles.indexOfFirst { it.id == playback.tileId }
    val cellRects = remember { mutableStateMapOf<Int, Rect>() }
    var layerOrigin by remember { mutableStateOf(Offset.Zero) }
    val sideGap = with(LocalDensity.current) { sideGapDp.dp }
    val bottomGap = with(LocalDensity.current) { bottomGapDp.dp }
    Box(modifier = modifier) {
        PlayingGlowLayer(
            rect = cellRects[playingIndex],
            color = if (playingIndex >= 0) {
                LocalPalette.current.frameColor(tiles[playingIndex].color)
            } else {
                Color.Unspecified
            },
            alpha = playback.overlayAlpha,
            onOrigin = { layerOrigin = it },
            layerOrigin = layerOrigin,
        )
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(
                    start = sideGap,
                    end = sideGap,
                    bottom = bottomGap,
                ),
            verticalArrangement = Arrangement.spacedBy(ThemeTokens.gridGapDp),
        ) {
            for (row in 0 until spec.L) {
                Row(
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(ThemeTokens.gridGapDp),
                ) {
                    for (col in 0 until spec.S) {
                        val index = spec.tileIndexAt(row, col)
                        val tile = tiles.getOrNull(index)
                        TileView(
                            tile = tile,
                            // PGN1: tile numbers run through the whole store,
                            // so page 2 of 7×4 starts at 29, not at 1.
                            position = positionOffset + index + 1,
                            angle = angle,
                            unavailable = tile != null && tile.id in unavailableIds,
                            photoImporter = photoImporter,
                            // P6 (3.6): only the tile the engine tracks gets the overlay.
                            playback = if (tile != null && playback.tileId == tile.id) playback else null,
                            onTileTap = onTileTap,
                            onTileLongTap = onTileLongTap,
                            onPlayPause = onPlayPause,
                            // UX2 §3.2.1: publish the measured cell so the editor
                            // preview mirrors the tile's true aspect ratio.
                            onTileMeasured = { w, h ->
                                GridGeometryCache.record(spec.L, spec.S, w, h)
                            },
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .onGloballyPositioned { coords ->
                                    cellRects[index] = Rect(
                                        coords.positionInRoot(),
                                        Size(
                                            coords.size.width.toFloat(),
                                            coords.size.height.toFloat(),
                                        ),
                                    )
                                },
                        )
                    }
                }
            }
        }
    }
}

/**
 * DS2 §2.4: the glow of the playing tile — a rounded rect hugging the cell
 * and stepped into [ThemeTokens.playingGlowRings] concentric rings that
 * fade over [ThemeTokens.playingGlowBlurDp], so the ink reads ~70%
 * at the tile edge and decays to nothing outward with no hard rim. Drawn in
 * its own layer under the tiles (the first Box child): the grid never clips it
 * and the neighbours cover it where they overlap. [alpha] is the fade volume
 * (P6) — the glow dies together with the fade.
 */
@Composable
private fun PlayingGlowLayer(
    rect: Rect?,
    color: Color,
    alpha: Float,
    layerOrigin: Offset,
    onOrigin: (Offset) -> Unit,
) {
    if (rect == null || alpha <= 0f) return
    val density = LocalDensity.current
    Box(
        modifier = Modifier
            .fillMaxSize()
            .onGloballyPositioned { onOrigin(it.positionInRoot()) },
    ) {
        val spread = with(density) { ThemeTokens.playingGlowBlurDp.toPx() }
        val rings = ThemeTokens.playingGlowRings
        val step = spread / rings
        // Quadratic target profile: 70% ink at the tile edge, nothing at the
        // blur radius. The fade is stepped into [ThemeTokens.playingGlowRings]
        // thin concentric strokes that tile the annuli outside the tile edge
        // without overlapping, so each stroke's alpha is just the profile
        // value at its inner edge — monotonic, no hard rim, and no dependence
        // on RenderEffect blur (a no-op on some devices).
        fun target(distance: Float): Float {
            val t = (1f - distance / spread).coerceAtLeast(0f)
            return ThemeTokens.playingGlowEdgeAlpha * t * t * alpha
        }
        for (j in 0 until rings) {
            val ringAlpha = target(j * step)
            if (ringAlpha <= 0f) continue
            val grow = (j + 1) * step
            Box(
                modifier = Modifier
                    .offset {
                        IntOffset(
                            (rect.left - grow - layerOrigin.x).roundToInt(),
                            (rect.top - grow - layerOrigin.y).roundToInt(),
                        )
                    }
                    .size(
                        width = with(density) { (rect.width + grow + grow).toDp() },
                        height = with(density) { (rect.height + grow + grow).toDp() },
                    )
                    .border(
                        width = with(density) { step.toDp() },
                        color = color.copy(alpha = ringAlpha),
                        shape = RoundedCornerShape(
                            ThemeTokens.tileCornerRadiusDp + with(density) { grow.toDp() },
                        ),
                    ),
            )
        }
    }
}