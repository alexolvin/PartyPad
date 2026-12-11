package io.github.alexolvin.partypad.ui.main

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import kotlin.math.roundToInt
import io.github.alexolvin.partypad.R
import io.github.alexolvin.partypad.config.AppBackground
import io.github.alexolvin.partypad.config.ThemeTokens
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
 * DS4 §4: [bgKey] is the stored background key (`color:<key>` / `image:<1..5>`);
 * an image background paints the picture edge-to-edge (Coil, downsampled to the
 * target), the title ink comes from the top-strip brightness and a soft 0→35%
 * overlay sits under the title bar row.
 *
 * P3 gestures (3.2): long-tap on any tile (any state) opens the editor; a short
 * tap on a tile with a usable track plays it, while a short tap on a track-less
 * or unavailable tile opens the editor. [unavailableIds] are the tiles whose
 * audio URI failed the availability check (3.8).
 *
 * The tile itself is [io.github.alexolvin.partypad.ui.tile.TileView] — the
 * single tile component shared with the editor preview (UX2 §3.2.1, gate G9).
 */
@Composable
fun GridScreen(
    spec: GridSpec,
    tiles: List<Tile>,
    angle: Int,
    unavailableIds: Set<String>,
    photoImporter: PhotoImporter,
    playback: PlaybackUiState,
    bgKey: String?,
    onSettingsClick: () -> Unit,
    onTileTap: (Tile) -> Unit,
    onTileLongTap: (Tile) -> Unit,
) {
    val palette = LocalPalette.current
    val bg = AppBackground.fromKey(bgKey)
    val imageRes = bg.imageRes()
    val (bgTop, bgBottom) = bg.colorPair(palette)
    // DS4 §4.4: the image ink; the colour background keeps the DS3 pick.
    val imageInk = rememberImageInk(imageRes)
    val titleInk = if (bg is AppBackground.Image) {
        imageInk ?: MaterialTheme.colorScheme.onSurface
    } else {
        (bg as AppBackground.Color).choice.foreground(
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
        // DS4 §4.3: the picture fills the screen; Coil downsamples it to the
        // target size (no full 1440×3120 decode on small screens).
        if (imageRes != null) {
            AsyncImage(
                model = imageRes,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
        Column(modifier = Modifier.fillMaxSize()) {
            TopBar(
                onSettingsClick = onSettingsClick,
                foreground = titleInk,
                // DS4 §4.4: soft tint under the title row, over the picture.
                overlayInk = if (bg is AppBackground.Image) imageInk else null,
            )
            Grid(
                spec, tiles, angle, unavailableIds,
                photoImporter, playback, onTileTap, onTileLongTap,
                bottomGapDp = bottomGapDp,
                sideGapDp = sideGapDp,
                modifier = Modifier.weight(1f).fillMaxWidth(),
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
 */
@Composable
private fun TopBar(
    onSettingsClick: () -> Unit,
    foreground: Color,
    overlayInk: Color?,
) {
    // DS2 §2.1: title + «≡» on one 56 dp row directly below the status bar.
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
            text = stringResource(R.string.main_title),
            // DS3 §2.4: the ink contrast-picked against the chosen background.
            color = foreground,
            fontSize = ThemeTokens.topBarTitleSp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.weight(1f),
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
    bottomGapDp: Float,
    sideGapDp: Float,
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
                            position = index + 1,
                            angle = angle,
                            unavailable = tile != null && tile.id in unavailableIds,
                            photoImporter = photoImporter,
                            // P6 (3.6): only the tile the engine tracks gets the overlay.
                            playback = if (tile != null && playback.tileId == tile.id) playback else null,
                            onTileTap = onTileTap,
                            onTileLongTap = onTileLongTap,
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