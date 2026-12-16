package io.github.alexolvin.partypad.ui.tile

import android.content.Context
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag as composeTestTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import io.github.alexolvin.partypad.R
import io.github.alexolvin.partypad.config.ThemeTokens
import io.github.alexolvin.partypad.config.Tunables
import io.github.alexolvin.partypad.media.PhotoBounds
import io.github.alexolvin.partypad.domain.NameLimit
import io.github.alexolvin.partypad.domain.PhotoTransform
import io.github.alexolvin.partypad.domain.clipSeconds
import io.github.alexolvin.partypad.domain.PlaybackState
import io.github.alexolvin.partypad.domain.PlaybackUiState
import io.github.alexolvin.partypad.domain.Tile
import io.github.alexolvin.partypad.domain.TileColor
import io.github.alexolvin.partypad.media.PhotoImporter
import io.github.alexolvin.partypad.ui.main.TileSemantics
import io.github.alexolvin.partypad.ui.theme.LocalPalette
import java.io.File
import kotlin.math.max
import kotlin.math.min


/**
 * The single tile component (UX2 §3.2.1 / gate G9, DS1 §1.5): the grid AND the
 * editor preview are drawn by this one composable — [editing] is a parameter,
 * not a copy. In grid mode the tile is the tap target (3.2): the photo fills
 * the tile (Crop by the stored frame), a 2 dp colour frame, the bottom scrim
 * with the colour circle + name caption, and the music-off mark on a track-less
 * tile; the playing tile adds the colour glow and the round pause/play button
 * (PLAY1 §1), and every audio tile carries its clip length in whole seconds at
 * the top-right corner (PLAY1 §2). In
 * editing mode the badges drop out, the name becomes a text field on the tile
 * caption ([onNameChange]), a pencil chip opens the photo sheet
 * ([onPencilClick]) and the photo itself becomes a pan/zoom surface whose
 * normalised framing is stored per tile ([onTransformChange], §3.2.5) and drawn
 * identically here and in the grid at any L x S, angle and tile scale.
 *
 * The frame's bounds are independent of [angle] (T-P2-1); the border overlay is
 * drawn on top of the content so the frame colour stays visible (T-P2-4).
 */
@Composable
fun TileView(
    tile: Tile?,
    position: Int,
    angle: Int,
    unavailable: Boolean,
    photoImporter: PhotoImporter,
    playback: PlaybackUiState?,
    onTileTap: (Tile) -> Unit,
    onTileLongTap: (Tile) -> Unit,
    modifier: Modifier = Modifier,
    // PLAY1 §1: the round button over a playing tile pauses the clip; while
    // paused the button (and any tap on the tile) resumes it. The grid routes
    // it through the engine; the editor preview (playback = null) never shows
    // the button.
    onPlayPause: (Tile) -> Unit = { onTileTap(it) },
    editing: Boolean = false,
    onNameChange: (String) -> Unit = {},
    onPencilClick: () -> Unit = {},
    onTransformChange: (PhotoTransform) -> Unit = {},
    // §3.2.1: the editor preview is a magnified view of the grid tile, so every
    // fixed-dp dimension inside the tile scales with it — the caption inset
    // included. A constant-dp inset would give the preview a different content
    // aspect than the grid cell at the same L x S, and ContentScale.Crop would
    // then crop a different source region (UX2-E3 SSIM).
    contentInsetScale: Float = 1f,
    // UX2 §3.2.1: the grid publishes the measured tile rect (the tagged node,
    // without the shadow ring) so the editor preview shares the true aspect;
    // the editor preview passes null — it must not overwrite the cache.
    onTileMeasured: ((widthPx: Float, heightPx: Float) -> Unit)? = null,
) {
    val palette = LocalPalette.current
    val border = palette.frameColor(tile?.color ?: TileColor.GREY)
    // §4.1: the tile shrinks to 0.96 while pressed (DS1 §1.6 keeps the old
    // press feedback); the press state comes from the clickable's source.
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val pressScale by animateFloatAsState(
        targetValue = if (pressed) Tunables.tilePressedScale else 1f,
        animationSpec = tween(Tunables.tilePressAnimMs.toInt()),
        label = "tilePressScale",
    )
    // T-P8-5: resolved outside the semantics lambda (it is not @Composable).
    // Cached per (name, position, state): the grid recomposes every uiTickMs
    // while a tile plays, and the localized description is pure string work
    // (T-P6-4 janky-frames regression).
    val ctx = LocalContext.current
    // PLAY1 §1: the clip is transport-paused — the button shows the play
    // triangle and any tap on the tile resumes it.
    val paused = playback?.paused == true
    // Configuration-aware (lint G7): the localized state label is read through
    // stringResource, which recomposes on locale change; the expensive part —
    // the full description formatting — stays cached per state below.
    val stateText = stringResource(
        if (paused) R.string.state_paused else playbackStateRes(playback),
    )
    val tileDesc = remember(tile?.name, position, stateText) {
        tileContentDescription(tile, position, stateText, ctx)
    }
    // DS1 §1.6: the playing tile (incl. the fading one) carries the glow and
    // the stop button; IDLE (or no playback) keeps the static frame.
    val playing = playback != null && playback.state != PlaybackState.IDLE
    Box(
        modifier = modifier
            .graphicsLayer {
                scaleX = pressScale
                scaleY = pressScale
            }
            .then(
                if (editing) Modifier else Modifier.combinedClickable(
                    interactionSource = interactionSource,
                    onClick = { tile?.let(onTileTap) },
                    onLongClick = { tile?.let(onTileLongTap) },
                ),
            ),
    ) {
        // DS2 §2.2: flat tile — no drawn shadow ring, no offset, no bevel: the
        // face fills the cell. The playing-tile glow is the grid's own layer
        // under the tiles (DS2 §2.4), not a child of the tile.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .posTag(position, "tile")
                .ux8Layer(position, "tile")
                .then(
                    if (onTileMeasured != null) {
                        Modifier.onGloballyPositioned { coords ->
                            onTileMeasured(
                                coords.size.width.toFloat(),
                                coords.size.height.toFloat(),
                            )
                        }
                    } else {
                        Modifier
                    },
                )
                .semantics {
                    // T-P6-1/2: the tile reports the engine state + the arc angle
                    // (the arc itself is gone in DS1 §1.6 — the semantics stay).
                    this[TileSemantics.PlaybackStateKey] = (playback?.state ?: PlaybackState.IDLE).name
                    this[TileSemantics.ProgressArcDegKey] = arcDegFor(playback)
                    this[TileSemantics.PausedKey] = paused
                    // T-P8-5: the tile announces "Tile N, <name>, <state>" (ru: «Плитка N,
                    // <имя>, <состояние>»); track-less tiles drop the empty name segment.
                    contentDescription = tileDesc
                }
                .clip(RoundedCornerShape(ThemeTokens.tileCornerRadiusDp))
                // ICON1 §3.2: the editor preview card carries the mockup's own
                // gradient + outline, so the tile surface must not cover it.
                .background(
                    if (editing) Color.Transparent
                    else MaterialTheme.colorScheme.surface,
                ),
        ) {
            tile?.let {
                TileContent(
                    it, position, angle, unavailable,
                    photoImporter.photoFile(it.photoPath), editing,
                    onNameChange, onTransformChange, contentInsetScale,
                )
            }
            // DS1 §1.5: the flat 2 dp colour frame, drawn over the content so
            // the tile colour stays visible at every angle (T-P2-4). ICON1
            // §3.2: while editing, the preview card shows its own 1 dp outline
            // per the mockup — the tile frame would cover it.
            if (!editing) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .border(
                            ThemeTokens.tileBorderDp,
                            border,
                            RoundedCornerShape(ThemeTokens.tileCornerRadiusDp),
                        ),
                )
            }
            if (editing) {
                PencilChip(onClick = onPencilClick, modifier = Modifier.align(Alignment.TopEnd))
            }
        }
        // DS1 §1.6: the round pause/play button over a playing tile — outside
        // the clipped tile box so the 40 dp circle is not cut by the 16 dp
        // corners. PLAY1 §1: it pauses the clip and swaps to the play triangle.
        if (playing) {
            PlayPauseButton(
                paused = paused,
                onClick = { tile?.let(onPlayPause) },
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(
                        ThemeTokens.playingButtonInsetDp,
                    ),
            )
        }
        // PLAY1 §2: the clip length in whole seconds at the tile's top-right
        // corner (the owner's badge); the fraction is dropped (clipSeconds).
        if (!editing) {
            tile?.clipSeconds()?.let { seconds ->
                val desc = stringResource(R.string.tile_duration_desc, seconds)
                Text(
                    text = seconds.toString(),
                    color = Color.White,
                    fontSize = ThemeTokens.tileDurationSp,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(ThemeTokens.playingButtonInsetDp)
                        .semantics { contentDescription = desc },
                )
            }
        }
    }
}

/** T-P8-5: localized tile description «Tile N, <name>, <state>». Tiles without a
 *  name (and without a track) announce only the position and the playback state.
 *  Plain function (not @Composable): the caller resolves [stateText] once and
 *  caches the result (T-P6-4). */
private fun tileContentDescription(
    tile: Tile?,
    position: Int,
    stateText: String,
    ctx: Context,
): String {
    val name = tile?.name.orEmpty()
    // [position] is already 1-based (TileView receives index + 1).
    return if (name.isEmpty()) {
        ctx.getString(R.string.tile_content_desc_no_name, position, stateText)
    } else {
        ctx.getString(R.string.tile_content_desc, position, name, stateText)
    }
}

/** The localized playback-state string resource for [playback] (IDLE when null). */
private fun playbackStateRes(playback: PlaybackUiState?): Int =
    when (playback?.state ?: PlaybackState.IDLE) {
        PlaybackState.IDLE -> R.string.state_idle
        PlaybackState.STARTING -> R.string.state_starting
        PlaybackState.PLAYING -> R.string.state_playing
        PlaybackState.FADING -> R.string.state_fading
    }

/**
 * The progress-arc angle reported through the semantics (T-P6-2): STARTING reports
 * the spin phase, PLAYING/FADING the progress sweep (0..360, clockwise from 12
 * o'clock); IDLE reports 0. Degrees, from the same [PlaybackUiState] the overlay
 * draws. DS1 §1.6 removed the drawn arc — the reported value is unchanged.
 */
private fun arcDegFor(playback: PlaybackUiState?): Float {
    if (playback == null) return 0f
    val fullDeg = Tunables.orientationFullDeg.toFloat()
    return if (playback.state == PlaybackState.STARTING) playback.phase * fullDeg
    else playback.progress * fullDeg
}

/**
 * PLAY1 §1 / DS1 §1.6: the round button over a playing tile — a
 * semi-transparent dark circle with the white pause glyph while the clip
 * plays and the white play triangle while it is paused. Tapping it pauses or
 * resumes the clip; the tile tap itself keeps the old smooth stop (3.2).
 */
@Composable
private fun PlayPauseButton(
    paused: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val description = stringResource(
        if (paused) R.string.tile_button_resume else R.string.tile_button_pause,
    )
    Box(
        modifier = modifier
            .composeTestTag("btn_stop")
            .semantics { contentDescription = description }
            .size(ThemeTokens.playingButtonDp)
            .clip(CircleShape)
            .background(LocalPalette.current.playingButtonFill)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val ink = Color.White
            if (paused) {
                // PLAY1 §1: the play triangle, optically centred — the
                // centroid of a right-pointing triangle sits a third of the
                // way in, so the shape nudges right of the geometric centre.
                val s = size.width * ThemeTokens.playGlyphFraction
                val cx = size.width / Tunables.halfDivisor.toFloat() +
                    s * ThemeTokens.playGlyphCenterNudgeFraction
                val cy = size.height / Tunables.halfDivisor.toFloat()
                val triangle = Path().apply {
                    moveTo(
                        cx - s * ThemeTokens.playGlyphBaseFraction,
                        cy - s * ThemeTokens.playGlyphTipFraction,
                    )
                    lineTo(cx + s * ThemeTokens.playGlyphTipFraction, cy)
                    lineTo(
                        cx - s * ThemeTokens.playGlyphBaseFraction,
                        cy + s * ThemeTokens.playGlyphTipFraction,
                    )
                    close()
                }
                drawPath(triangle, ink)
            } else {
                val bar = ThemeTokens.pauseBarWidthDp.toPx()
                val gap = ThemeTokens.pauseBarGapDp.toPx()
                val h = size.height * ThemeTokens.pauseBarHeightFraction
                val halfW = size.width / Tunables.halfDivisor.toFloat()
                val top = size.height / Tunables.halfDivisor.toFloat() - h / Tunables.halfDivisor.toFloat()
                val corner = CornerRadius(ThemeTokens.pauseBarCornerRadiusDp.toPx())
                drawRoundRect(
                    ink,
                    topLeft = Offset(halfW - gap / Tunables.halfDivisor.toFloat() - bar, top),
                    size = Size(bar, h),
                    cornerRadius = corner,
                )
                drawRoundRect(
                    ink,
                    topLeft = Offset(halfW + gap / Tunables.halfDivisor.toFloat(), top),
                    size = Size(bar, h),
                    cornerRadius = corner,
                )
            }
        }
    }
}

/**
 * The rotating tile content (3.1, DS1 §1.5). At 90/270 the content is laid out
 * with swapped width/height constraints (more room for a wide name), then
 * rotated — so the name is never clipped (T-P2-3). The content is sized to the
 * tile and centered, so rotating it maps it back onto the tile frame. In
 * [editing] mode the caption is a text field (§3.2.4) and the photo a pan/zoom
 * surface (§3.2.5).
 */
@Composable
private fun TileContent(
    tile: Tile,
    position: Int,
    angle: Int,
    unavailable: Boolean,
    photoFile: File?,
    editing: Boolean,
    onNameChange: (String) -> Unit,
    onTransformChange: (PhotoTransform) -> Unit,
    contentInsetScale: Float,
) {
    val palette = LocalPalette.current
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val density = LocalDensity.current
        val wPx = with(density) { maxWidth.roundToPx() }
        val hPx = with(density) { maxHeight.roundToPx() }
        val swap = angle in Tunables.constraintSwapAngles
        // DS2 §2.3: the content layer is the tile itself; at 90/270 the photo
        // layer is cover-zoomed by the tile aspect, so the rotated layer covers
        // the tile entirely and the tile shape crops the excess — no background
        // pixels inside the frame at any angle. The zoom stays off the caption
        // and the scrim: they anchor to the tile edges and rotate with it.
        // UX7 §1: the exact max/min ratio left the rotated layer FLUSH with the
        // tile's short edge — rasterization antialiases that seam and the page
        // background bleeds through as a strip at 90/270. The margin pushes the
        // layer Tunables.tileCoverMarginPx past each edge; the tile shape crops
        // the excess.
        val coverScale = if (swap) {
            maxOf(
                (wPx + Tunables.tileCoverMarginPx).toFloat() / hPx,
                (hPx + Tunables.tileCoverMarginPx).toFloat() / wPx,
            )
        } else {
            1f
        }
        // §4.2/DS1 §1.5: the content box is the tile itself (inset 0) — the
        // photo fills the tile, the caption draws over it inside the 2 dp frame.
        val insetPx = with(density) { ThemeTokens.tileContentInsetDp.toPx() } * contentInsetScale
        // UX6 §2: the Cover base draw's own size, centred in the cell. The
        // image view is sized to it instead of fillMaxSize: Crop's internal
        // alignment inside a larger view was proven start-anchored in this
        // Compose/Coil stack (UX6 SSIM bands put the photo edge at offsetX
        // instead of the centred Cover edge), and a view whose aspect equals
        // the photo's fills exactly — the base draw becomes alignment-
        // independent and matches the crop screen's centred geometry.
        val photoAspect = remember(photoFile) { PhotoBounds.aspect(photoFile) }
        val coverFrac = if (photoAspect != null && hPx > 0) {
            PhotoTransform.coverFractions(photoAspect, wPx.toFloat() / hPx)
        } else {
            1f to 1f
        }
        val coverW = with(density) { (wPx * coverFrac.first).toFloat().toDp() }
        val coverH = with(density) { (hPx * coverFrac.second).toFloat().toDp() }
        // T-P2-3: the name caption fills the content box (fillMaxWidth), so the
        // auto-fit measurement must use the inset box, not the raw tile.
        // DS3 §2.3: at 90/270 the caption layer keeps the T-P2-3 swapped layout
        // (the photo cover-zoom replaced it for the photo only): its box is the
        // swapped cell size, centre-aligned so rotating it maps back onto the
        // tile frame — the caption row then runs along the cell's shorter screen
        // edge instead of overflowing it.
        val capW = if (swap) hPx else wPx
        val capH = if (swap) wPx else hPx
        // UX9 §2: the scrim depth is nameScrimFraction of the TILE height at
        // every angle (DS1 §1.5); at 90/270 the tile height is capW (the
        // caption box width), so the fraction rides capW there.
        val scrimDepthPx = ThemeTokens.nameScrimFraction * (if (swap) capW else capH)
        val nameW = (capW - insetPx).toInt()
        val nameH = (capH - insetPx).toInt()
        Box(
            modifier = Modifier
                .posTag(position, "content")
                .ux8Layer(position, "content")
                .semantics { this[TileSemantics.contentAngle] = angle }
                .fillMaxSize()
                .rotate(angle.toFloat()),
        ) {
            // DS2 §2.3: the photo sub-layer — cover-zoomed by the tile aspect at
            // 90/270 so the rotated content covers the tile entirely; the tile
            // shape crops the excess. The scrim and caption stay outside this
            // zoom and anchor to the tile edges.
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .ux8Layer(position, "photoBox")
                    .graphicsLayer {
                        scaleX = coverScale
                        scaleY = coverScale
                    },
                contentAlignment = Alignment.Center,
            ) {
                // DS1 §1.5: the photo fills the tile (Crop by the stored frame);
                // the gradient placeholder shows when absent.
                if (photoFile != null) {
                    AsyncImage(
                        model = photoFile,
                        contentDescription = null,
                        // DS1 §1.5: Crop base draw — the view is the cover box
                        // itself (same aspect as the photo, centred in the cell),
                        // so Crop fills it exactly with no internal alignment to
                        // depend on; the stored framing ([onTransformChange])
                        // zooms/shifts it; identical here and in the grid at any
                        // tile size/angle (UX2-E3 SSIM, UX6 §2).
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            // requiredSize, not size: the cover box is wider (or
                            // taller) than the cell, and `.size()` clamps down to
                            // the parent constraint — Crop then re-enters the view
                            // with its own (start-anchored) alignment. requiredSize
                            // takes the cover box regardless (UX9 precedent), so
                            // Crop's aspect equals the view's and fills it exactly.
                            .requiredSize(coverW, coverH)
                            .posTag(position, "photo")
                            .ux8Layer(position, "photo")
                            // §3.2.5: the stored normalised framing, centred zoom +
                            // offset relative to the content box — identical in the
                            // grid and the editor at any tile size/angle. The offset
                            // denominator is the tile itself (the photo box), so the
                            // framed region matches the crop screen and the editor
                            // preview at any magnification (UX6 §2).
                            .graphicsLayer {
                                scaleX = tile.photoTransform.scale
                                scaleY = tile.photoTransform.scale
                                translationX = tile.photoTransform.offsetX * (wPx - insetPx)
                                translationY = tile.photoTransform.offsetY * (hPx - insetPx)
                            }
                            .then(
                                if (editing) {
                                    Modifier
                                        // §3.2.6: double tap resets the framing. The
                                        // tap detector runs before the transform
                                        // detector: the transform detector consumes
                                        // what it handles, and a detector later in
                                        // the chain would never see a clean tap
                                        // (UX2-E2 double-tap reset).
                                        // WP4 §2.2: the pan/zoom gestures moved to the
                                        // full-screen crop screen; on the preview only
                                        // the double-tap reset (§3.2.6) remains.
                                        .pointerInput(Unit) {
                                            detectTapGestures(
                                                onDoubleTap = {
                                                    onTransformChange(PhotoTransform.Identity)
                                                },
                                            )
                                        }
                                } else Modifier,
                            ),
                    )
                } else {
                    // §3.2.4: in editing mode the caption ink overrides the muted
                    // silhouette tint so the typed name keeps 4.5:1 (U1-2).
                    Placeholder(
                        tile,
                        modifier = Modifier.fillMaxSize().ux8Layer(position, "placeholder"),
                        inkOverride = if (editing) LocalPalette.current.onSurface else null,
                        editing = editing,
                    )
                }
            }
        }
        // DS3 §2.3: the scrim and caption live in their own rotated layer, laid
        // out in the swapped box (centre-aligned so the rotation keeps the cell
        // footprint); at 0/180 the box equals the cell and nothing changes.
        // UX9 §1: requiredSize, not size — at 90/270 the parent's tight
        // constraints clamp `.size()` down to min(w,h)×min(w,h), leaving
        // |w−h|/2 px uncovered strips; requiredSize always takes the given
        // size regardless of the incoming constraints (the tile shape crops
        // the excess).
        Box(
            modifier = Modifier
                .align(Alignment.Center)
                .ux8Layer(position, "caption")
                .requiredSize(with(density) { capW.toDp() }, with(density) { capH.toDp() })
                .rotate(angle.toFloat()),
        ) {
            // DS1 §1.5: the bottom scrim — transparent → black 60% over the
            // bottom 40% of the tile height; the caption draws over it and
            // rotates with the content like every other tile element. ICON1
            // §3.2 skipped the scrim while editing; ICON1b §1 restores it for
            // a bound photo (white name on the darkening) — without a photo
            // the card gradient stays clean and the ink follows the palette.
            if (!editing || tile.photoPath != null) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        // UX9 §2: the depth is nameScrimFraction × the TILE
                        // height at every angle — fillMaxHeight would take the
                        // fraction of the caption box height, which at 90/270
                        // is the tile width (0.4×480 = 192 px instead of
                        // 0.4×719 = 288 px in the 6-tile grid). requiredHeight,
                        // not height: the caption box's own constraints clamp
                        // `.height()` the same way they clamp the caption's
                        // `.size()` (R3 measured 224 instead of 274 at 90° in
                        // the 3×4 grid, tile 224×684); the tile shape crops
                        // any excess past the tile edge.
                        .requiredHeight(with(density) { scrimDepthPx.toDp() })
                        .align(Alignment.BottomCenter)
                        .ux8Layer(position, "scrim")
                        .background(
                            Brush.verticalGradient(
                                0f to Color.Transparent,
                                ThemeTokens.nameScrimMidStop to Color.Black
                                    .copy(alpha = ThemeTokens.nameScrimMidAlpha),
                                1f to Color.Black.copy(alpha =
                                    ThemeTokens.nameGradientAlpha),
                            ),
                        ),
                )
            }
            if (editing) {
                EditableNameLabel(
                    name = tile.name,
                    contentW = nameW,
                    contentH = nameH,
                    chromeScale = contentInsetScale,
                    circleColor = palette.frameColor(tile.color),
                    // ICON1b §1: white on the restored scrim (photo bound),
                    // palette ink on the bare card gradient — the light theme
                    // gets dark ink there, ≥ 4.5:1 over the card.
                    ink = if (tile.photoPath != null) {
                        Color.White
                    } else {
                        palette.onSurface
                    },
                    onNameChange = onNameChange,
                    modifier = Modifier.align(Alignment.BottomStart),
                )
            } else {
                NameLabel(
                    name = tile.name,
                    contentW = nameW,
                    contentH = nameH,
                    position = position,
                    chromeScale = contentInsetScale,
                    circleColor = palette.frameColor(tile.color),
                    modifier = Modifier.align(Alignment.BottomStart).ux8Layer(position, "nameRow"),
                )
                if (tile.audioUri == null) {
                    // DS1 §1.5: the muted music-off mark on a track-less tile
                    // (the old text badge is gone; the content description
                    // keeps the «нет трека» announcement for T-P3-7).
                    NoTrackMark(
                        position = position,
                        chromeScale = contentInsetScale,
                        modifier = Modifier.align(Alignment.TopEnd),
                    )
                } else if (unavailable) {
                    TrackBadge(
                        position = position,
                        chromeScale = contentInsetScale,
                        modifier = Modifier.align(Alignment.TopEnd),
                    )
                }
            }
        }
    }
}

/** §3.2.3 / DS5 §2.2: the pencil — a round dark 48 dp button in the top-right
 *  corner that opens the photo sheet (the 4 dp padding keeps the touch target
 *  at ≥ 48 dp on top of the visible circle). */
@Composable
private fun PencilChip(onClick: () -> Unit, modifier: Modifier = Modifier) {
    // E5: the description lives on the clickable box (the focusable a11y node,
    // >= 48 dp), not on the glyph — a screen reader must announce the control
    // itself, and the touch-target check measures this node's bounds.
    val description = stringResource(R.string.editor_photo_edit)
    Box(
        modifier = modifier
            .composeTestTag("btn_photo_edit")
            .semantics { contentDescription = description }
            .padding(ThemeTokens.editorPencilPadDp)
            .size(ThemeTokens.iconButtonTouchDp)
            .clip(CircleShape)
            .background(ThemeTokens.badgeBackground)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = Icons.Filled.Edit,
            contentDescription = null,
            tint = ThemeTokens.badgeOnBackground,
            modifier = Modifier.size(ThemeTokens.editorPencilIconSizeDp),
        )
    }
}

/**
 * DS1 §1.5: the no-photo tile — the tile colour as a vertical gradient
 * (lighter at the top) with the muted silhouette centred. In editing mode the
 * ink overrides keep the caption/placeholder readable on the tint.
 */
@Composable
private fun Placeholder(
    tile: Tile,
    modifier: Modifier = Modifier,
    inkOverride: Color? = null,
    editing: Boolean = false,
) {
    val palette = LocalPalette.current
    val border = palette.frameColor(tile.color)
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
        modifier = modifier.then(
            // ICON1 §3.2: the tint gradient is the grid tile's look; while
            // editing, the preview card's own gradient shows through instead.
            if (editing) {
                Modifier
            } else {
                Modifier.background(
                    Brush.verticalGradient(
                        listOf(
                            ThemeTokens.lighten(border, ThemeTokens.placeholderTopLightShift),
                            border,
                        ),
                    ),
                )
            },
        ),
    ) {
        Icon(
            imageVector = Icons.Filled.Person,
            contentDescription = null,
            tint = inkOverride ?: palette.placeholderIcon,
            modifier = Modifier.size(ThemeTokens.placeholderIconSizeDp),
        )
        Text(
            text = stringResource(R.string.no_photo),
            color = inkOverride ?: palette.placeholderText,
            style = TextStyle(fontSize = ThemeTokens.positionBadgeFontSp),
        )
    }
}

/**
 * DS1 §1.5: the muted music-off mark (18 dp) on a track-less tile, top-right.
 * Drawn by hand (no icons-extended dependency): a note head + stem crossed by a
 * slash; the «нет трека» content description stays on the mark (T-P3-7).
 */
@Composable
private fun NoTrackMark(
    position: Int,
    modifier: Modifier = Modifier,
    chromeScale: Float = 1f,
) {
    val text = stringResource(R.string.no_track)
    val ink = LocalPalette.current.placeholderIcon
    Canvas(
        modifier = modifier
            .posTag(position, "trackbadge")
            .semantics { contentDescription = text }
            .size((ThemeTokens.noTrackIconDp.value * chromeScale).dp),
    ) {
        val stroke = size.width * ThemeTokens.noTrackStrokeFraction
        val headCx = size.width * ThemeTokens.noTrackHeadCx
        val headCy = size.height * ThemeTokens.noTrackHeadCy
        val headR = size.width * ThemeTokens.noTrackHeadR
        val stemW = size.width * ThemeTokens.noTrackStemW
        val stemTop = size.height * ThemeTokens.noTrackStemTop
        val slashInset = size.width * ThemeTokens.noTrackSlashInset
        drawCircle(ink, radius = headR, center = Offset(headCx, headCy))
        drawRect(
            ink,
            topLeft = Offset(headCx, stemTop),
            size = Size(stemW, headCy - stemTop),
        )
        drawLine(
            ink,
            start = Offset(slashInset, size.height - slashInset),
            end = Offset(size.width - slashInset, slashInset),
            strokeWidth = stroke,
        )
    }
}

/**
 * The audio-unavailability chip (3.8): «недоступен» when the bound URI failed
 * the availability check (a track-less tile shows [NoTrackMark] instead). The
 * text doubles as the content description (T-P3-7 reads it from the chip).
 */
@Composable
private fun TrackBadge(
    position: Int,
    modifier: Modifier = Modifier,
    chromeScale: Float = 1f,
) {
    val text = stringResource(R.string.unavailable)
    Text(
        text = text,
        color = ThemeTokens.badgeOnBackground,
        style = TextStyle(fontSize = (ThemeTokens.positionBadgeFontSp.value * chromeScale).sp),
        maxLines = 1,
        modifier = modifier
            .posTag(position, "trackbadge")
            .semantics { contentDescription = text }
            .padding((ThemeTokens.positionBadgePadDp.value * chromeScale).dp)
            .background(
                ThemeTokens.badgeBackground,
                RoundedCornerShape(ThemeTokens.tileCornerRadiusDp),
            ),
    )
}

/** The auto-fit name font: the largest size in [min..max] that fits one line
 *  (3.1); shared by the grid caption and the editor field (§3.2.4). The caption
 *  reserves its inset, colour circle and gap from [contentW].
 *  [chromeScale] (the editor preview magnification) scales the inset and the
 *  chosen size so the caption keeps the same proportions at any magnification. */
@Composable
private fun fitNameSp(
    name: String,
    contentW: Int,
    contentH: Int,
    chromeScale: Float,
    weight: FontWeight = FontWeight.Medium,
): TextUnit {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    // The reserved caption chrome: inset, circle, gap, inset (the row padding
    // on both sides plus the circle and the gap between circle and name).
    val reservedPx = with(density) {
        (
            ThemeTokens.captionInsetDp + ThemeTokens.captionCircleDp +
                ThemeTokens.captionGapDp + ThemeTokens.captionInsetDp
            ).toPx() * chromeScale
    }
    // The search is pure text measurement: cached per (name, box, scale) so the
    // per-tick recompositions during playback do not re-run it (T-P6-4).
    return remember(name, contentW, contentH, chromeScale) {
        val textW = (contentW - reservedPx.toInt()).coerceAtLeast(1)
        val minSp = ThemeTokens.nameFontMinSp.value.toInt()
        val maxSp = ThemeTokens.nameFontMaxSp.value.toInt()
        val step = ((maxSp - minSp) / Tunables.fontFitSteps).coerceAtLeast(1)
        var chosen = minSp
        for (s in maxSp downTo minSp step step) {
            val result = measurer.measure(
                text = AnnotatedString(name),
                // The caption draws with the caller's weight (DS1: Medium on
                // the grid, DS5 §2.2: Bold on the editor): measure with the
                // same weight, or the wider drawn glyphs overflow the box the
                // measurement deemed safe (T-P2-3 / NameFitTest).
                style = TextStyle(
                    fontSize = (s * chromeScale).sp,
                    fontWeight = weight,
                ),
                maxLines = 1,
                softWrap = false,
                constraints = Constraints(maxWidth = textW, maxHeight = contentH),
            )
            if (!result.hasVisualOverflow) {
                chosen = s
                break
            }
        }
        (chosen * chromeScale).sp
    }
}

/**
 * The grid name caption (DS1 §1.5): bottom-left, 12 dp inset — the tile colour
 * circle + the auto-fit name (white, up to 18 sp, Medium) over the scrim.
 */
@Composable
private fun NameLabel(
    name: String,
    contentW: Int,
    contentH: Int,
    position: Int,
    chromeScale: Float,
    circleColor: Color,
    modifier: Modifier = Modifier,
) {
    // UX7 §4a: the colour dot shows ALWAYS — an empty name hides only the text,
    // never the circle (the old early-return dropped the whole caption row).
    val hasName = name.isNotEmpty()
    val fitSp =
        if (hasName) fitNameSp(name, contentW, contentH, chromeScale)
        else ThemeTokens.nameFontMinSp
    var overflow by remember { mutableStateOf(false) }
    CaptionRow(
        chromeScale = chromeScale,
        modifier = modifier,
        circleColor = circleColor,
        content = {
            if (!hasName) return@CaptionRow
            Text(
                text = name,
                color = ThemeTokens.badgeOnBackground,
                style = TextStyle(
                    fontSize = fitSp,
                    fontWeight = FontWeight.Medium,
                ),
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Clip,
                onTextLayout = { r: TextLayoutResult ->
                    overflow = r.hasVisualOverflow
                },
                modifier = Modifier
                    .posTag(position, "name")
                    .semantics { this[TileSemantics.nameOverflows] = overflow },
            )
        },
    )
}

/**
 * §3.2.4 / DS5 §2.2: the name typed directly on the preview — a text field on
 * the tile caption (circle + field), same inset as [NameLabel] but BOLD and
 * large per the owner's mockup; empty shows the «Имя»/«Name» placeholder. The
 * activity owns the limit and the debounced write (§3.1.2).
 */
@Composable
private fun EditableNameLabel(
    name: String,
    contentW: Int,
    contentH: Int,
    chromeScale: Float,
    circleColor: Color,
    ink: Color,
    onNameChange: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val fitSp = fitNameSp(
        if (name.isEmpty()) placeholderName() else name,
        contentW,
        contentH,
        chromeScale,
        weight = FontWeight.Bold,
    )
    CaptionRow(
        chromeScale = chromeScale,
        modifier = modifier,
        circleColor = circleColor,
        content = {
            BasicTextField(
                value = name,
                onValueChange = { onNameChange(NameLimit.truncate(it)) },
                textStyle = TextStyle(
                    fontSize = fitSp,
                    color = ink,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Start,
                ),
                cursorBrush = SolidColor(ink),
                decorationBox = { inner ->
                    if (name.isEmpty()) {
                        // U1-2: full-strength ink — a dimmed placeholder over
                        // the scrim fell below the 4.5 text threshold.
                        Text(
                            text = placeholderName(),
                            color = ink,
                            style = TextStyle(
                                fontSize = fitSp,
                                fontWeight = FontWeight.Bold,
                            ),
                        )
                    }
                    inner()
                },
                modifier = Modifier.composeTestTag("field_name"),
            )
        },
    )
}

/** The caption row (DS1 §1.5): colour circle + name/field, bottom-left over the
 *  scrim; the circle scales with the editor preview magnification. */
@Composable
private fun CaptionRow(
    chromeScale: Float,
    circleColor: Color,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Row(
        modifier = modifier.padding(
            (ThemeTokens.captionInsetDp.value * chromeScale).dp,
        ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(
            (ThemeTokens.captionGapDp.value * chromeScale).dp,
        ),
    ) {
        Box(
            modifier = Modifier
                .size((ThemeTokens.captionCircleDp.value * chromeScale).dp)
                .clip(CircleShape)
                .background(circleColor),
        )
        content()
    }
}

@Composable
private fun placeholderName(): String = stringResource(R.string.editor_name_placeholder)

/** Position chip; shared with the editor mini-map cells (UX2 §3.5).
 *  [chromeScale] scales the chip with the editor preview magnification (§3.2.1);
 *  the mini-map keeps the default 1f. DS1 §1.5 removed the chip from the grid
 *  tile — the mini-map keeps it (DS1 §2.2: numbers stay in the schema). */
@Composable
internal fun PositionBadge(
    position: Int,
    modifier: Modifier = Modifier,
    chromeScale: Float = 1f,
) {
    Text(
        text = position.toString(),
        color = ThemeTokens.badgeOnBackground,
        style = TextStyle(fontSize = (ThemeTokens.positionBadgeFontSp.value * chromeScale).sp),
        modifier = modifier
            .posTag(position, "posbadge")
            .padding((ThemeTokens.positionBadgePadDp.value * chromeScale).dp)
            .background(
                ThemeTokens.badgeBackground,
                RoundedCornerShape(ThemeTokens.tileCornerRadiusDp),
            ),
    )
}

private fun Modifier.posTag(position: Int, kind: String): Modifier =
    this.composeTestTag(kind + "_" + position)

/**
 * UX8 §1: diagnostic layer measurement (debug/preview only — the probe hook is
 * null in release, so this is a no-op there). Reports the layer's LAYOUT size
 * and window position through [TileLayoutProbe]; see the hook doc for why the
 * rotated/zoomed footprints are derived from these numbers in the report.
 */
private fun Modifier.ux8Layer(position: Int, layer: String): Modifier {
    val hook = TileLayoutProbe.onLayer ?: return this
    return this.onGloballyPositioned { coords ->
        val loc = coords.localToWindow(Offset.Zero)
        hook(
            position,
            layer,
            coords.size.width,
            coords.size.height,
            loc.x.toInt(),
            loc.y.toInt(),
        )
    }
}