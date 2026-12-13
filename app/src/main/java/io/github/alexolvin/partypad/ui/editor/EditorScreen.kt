package io.github.alexolvin.partypad.ui.editor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.BoxWithConstraintsScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.KeyboardArrowLeft
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import io.github.alexolvin.partypad.R
import io.github.alexolvin.partypad.config.StandardConstants.HALF_F
import io.github.alexolvin.partypad.config.ThemeTokens
import io.github.alexolvin.partypad.config.Tunables
import io.github.alexolvin.partypad.domain.GainSnap
import io.github.alexolvin.partypad.domain.GridSpec
import io.github.alexolvin.partypad.domain.PhotoTransform
import io.github.alexolvin.partypad.domain.TimeCode
import io.github.alexolvin.partypad.domain.Tile
import io.github.alexolvin.partypad.domain.TileColor
import io.github.alexolvin.partypad.media.PhotoImporter
import io.github.alexolvin.partypad.ui.common.FeedbackLink
import io.github.alexolvin.partypad.ui.main.GridGeometryCache
import io.github.alexolvin.partypad.ui.tile.TileView
import io.github.alexolvin.partypad.ui.theme.LocalPalette
import kotlin.math.roundToInt

/**
 * The tile editor (UX2 §3), Telegram-style: the preview at the top IS the grid's
 * [TileView] (§3.2.1, gate G9) with the name typed on it (§3.2.4) and the photo
 * a pan/zoom surface (§3.2.5), the pencil opens the photo sheet (§3.3). DS2 §3
 * rearranges the row and the blocks below it; DS3 §3 rebuilds the top row:
 * preview, position table and colour table share the row height (§3.1), the
 * scheme is ONE rectangle divided into shared-border L × S cells (§3.2), the
 * eight colours stand in a matching 2 × 4 table of square cells (§3.3), the
 * section headers are gone (§3.4) and under the track field the blocks run in
 * the order waveform → boundary buttons → playback buttons → the three
 * regulators (§3.6), separated by hairlines. No Save button (§3.1): every
 * change is written to the DB by the activity as it happens.
 *
 * DS2 §3.8: the playback row is five icon buttons; the one that started the
 * running preview ([playingSource]) is tinted with the accent, and «Сбросить»
 * asks for confirmation in a dialog owned by the activity.
 *
 * DS5 §2 (owner's design mock, kept locally): the look and the
 * arrangement change, the logic does not — the top bar is the settings screen's
 * (back arrow + bold title, DS4 §3), the preview sits in a 20 dp outlined card
 * with the round dark pencil top-right and the colour circle + bold name
 * bottom-left, the position becomes a grid of separate L × S buttons and the
 * colours a 2 × 4 grid of rounded squares (6 dp gaps, current/selected
 * accented), the track field is 56 dp `surfaceContainerHigh`, the four boundary
 * buttons are equal outlined 64 dp cards with the time labels centred under
 * each pair, and the five playback icons share ONE outlined 72 dp card.
 */
@Composable
fun EditorScreen(
    draft: EditorDraft,
    tiles: List<Tile>,
    gridSpec: GridSpec,
    angle: Int,
    position: Int,
    photoImporter: PhotoImporter,
    waveform: WaveformUi?,
    showPhotoSheet: Boolean,
    playingSource: PreviewSource?,
    /** UX12 §1: the quantized playback position the «^» buttons set — the
     *  screen uses it only for the enabled state; the activity applies it. */
    boundaryTargetMs: Long,
    /** UX12 §1: playback has occurred since the editor opened — the «^»
     *  buttons stay disabled until the first run. */
    hasPlayback: Boolean,
    onNameChange: (String) -> Unit,
    onColorChange: (TileColor) -> Unit,
    onTransformChange: (PhotoTransform) -> Unit,
    onPencilClick: () -> Unit,
    onCropPhoto: () -> Unit,
    onFrameAspect: (Float) -> Unit,
    onDismissSheet: () -> Unit,
    onTakePhoto: () -> Unit,
    onChoosePhoto: () -> Unit,
    onRemovePhoto: () -> Unit,
    onPickAudio: () -> Unit,
    onWaveformAction: (WaveformAction) -> Unit,
    onMoveTo: (Int) -> Unit,
    onFadeInChange: (Int) -> Unit,
    onFadeOutChange: (Int) -> Unit,
    onGainChange: (Int) -> Unit,
    /** UX12 §2: (band index, value in tenths of a dB) — the activity clamps,
     *  persists the group and retargets the live EQ processor. */
    onEqChange: (Int, Int) -> Unit,
    onBack: () -> Unit,
) {
    // The outer box is finite (no scroll inside it) so the preview geometry can
    // be derived from the real window size; the content below scrolls. The bars
    // padding lives on the scrolling content, NOT on the constraint scope: the
    // grid paints edge-to-edge, so the preview aspect must mirror the grid's
    // FULL-window cell aspect (§3.2.1).
    // ICON1 §3.1: the screen paints in full-width bands (A–E) — this is the
    // base band colour; each EditorBand paints its own band over it.
    val palette = LocalPalette.current
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.editorBandTop),
    ) {
        val density = LocalDensity.current
        val measuredCell = GridGeometryCache.cellFor(gridSpec.L, gridSpec.S)
            ?.let { (wPx, hPx) -> with(density) { wPx.toDp() to hPx.toDp() } }
        val geo = editorGeometry(gridSpec, measuredCell)
        // WP4 §2.2: the crop screen frames the photo in the tile content aspect,
        // so the framed region is pixel-identical to the tile render.
        LaunchedEffect(geo) { onFrameAspect(geo.contentAspect) }
        // Captured at the constraint scope: the scrolling content below reads
        // these (nested lambdas cannot reach the scope receiver).
        val availWidth = maxWidth
        // ICON1 §3.1: five full-width bands (A–E) separated by 1 dp lines —
        // the alternating bands are part of the design, so the horizontal
        // padding moves INSIDE the bands and the band colours reach the
        // screen edges.
        Column(
            modifier = Modifier
                .fillMaxSize()
                .systemBarsPadding()
                .verticalScroll(rememberScrollState()),
        ) {
            // Band A — title + preview row (DS5 §2.1, UX6 §3).
            EditorBand(glow = true) {
                // DS5 §2.1: the settings screen's top panel — «‹» left and the
                // bold title, like DS4 §3.
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(ThemeTokens.topBarRowDp)
                        .testTag("editor_title"),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .size(ThemeTokens.iconButtonTouchDp)
                            .testTag("btn_editor_back")
                            .clickable(onClick = onBack),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.settings_back),
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(ThemeTokens.settingsTopBarBackDp),
                        )
                    }
                    Spacer(Modifier.width(ThemeTokens.settingsRowIconGapDp))
                    Text(
                        text = stringResource(R.string.editor_title),
                        style = MaterialTheme.typography.titleLarge.copy(
                            fontSize = ThemeTokens.editorTitleSp,
                            fontWeight = FontWeight.Bold,
                        ),
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
                // UX6 §3 row 1: the preview left, the field miniature right of
                // it — the map scales to the preview height, tops aligned, the
                // whole L x S field visible.
                PreviewRow(
                    draft = draft,
                    angle = angle,
                    position = position,
                    geo = geo,
                    photoImporter = photoImporter,
                    tiles = tiles,
                    gridSpec = gridSpec,
                    availableWidth = availWidth - ThemeTokens.screenPaddingDp *
                        Tunables.halfDivisor,
                    selected = draft.color,
                    onNameChange = onNameChange,
                    onTransformChange = onTransformChange,
                    onPencilClick = onPencilClick,
                    onMoveTo = onMoveTo,
                    onColorChange = onColorChange,
                )
            }
            SectionDivider()
            // Band B — track field, waveform, boundary buttons (DS2 §3.6).
            EditorBand(mid = true) {
                TrackField(draft = draft, onPickAudio = onPickAudio)
                Spacer(Modifier.height(ThemeTokens.editorSectionGapDp))
                if (waveform != null && waveform.durationMs > 0) {
                    WaveformBlock(waveform, onWaveformAction)
                } else {
                    Text(
                        text = stringResource(R.string.editor_waveform_unavailable),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                Spacer(Modifier.height(ThemeTokens.editorSectionGapDp))
                BoundaryRow(
                    startMs = waveform?.startMs ?: draft.startMs ?: 0L,
                    endMs = waveform?.endMs ?: draft.endMs ?: 0L,
                    targetMs = boundaryTargetMs,
                    hasPlayback = hasPlayback,
                    onWaveformAction = onWaveformAction,
                )
            }
            SectionDivider()
            // Band C — playback card.
            EditorBand {
                PlaybackRow(
                    playing = waveform?.previewPlaying == true,
                    playingSource = playingSource,
                    onWaveformAction = onWaveformAction,
                )
            }
            SectionDivider()
            // Band D — the three param regulators.
            EditorBand(mid = true) {
                ParamSliderColumns(draft, onFadeInChange, onFadeOutChange, onGainChange)
            }
            SectionDivider()
            // UX12 §2: the five-band equalizer — its own band under the
            // regulators (the same band colour and rounding language as the
            // regulator panel), above the feedback link.
            EditorBand(mid = true) {
                EqPanel(eqDbX10 = draft.eqDbX10, onEqChange = onEqChange)
            }
            SectionDivider()
            // Band E — DS4 §5.2: the second feedback location — the «Написать
            // разработчику» settings row (§3) is the first.
            EditorBand {
                FeedbackLink()
            }
        }
        if (showPhotoSheet) {
            PhotoSheet(
                draft = draft,
                onDismissSheet = onDismissSheet,
                onTakePhoto = onTakePhoto,
                onChoosePhoto = onChoosePhoto,
                onCropPhoto = onCropPhoto,
                onRemovePhoto = onRemovePhoto,
            )
        }
    }
}

/** The preview geometry (UX2 §3.2.1): tile proportions of the on-screen grid at
 *  the current L x S; preview width = half the short screen side. UX4 §1.1: the
 *  editor is portrait-locked, so the grid frame is always the L × S column and
 *  the bottom panel (§1.2) replaces the old gear lane in the height budget. */
private data class EditorGeometry(
    val previewWidth: Dp,
    val previewHeight: Dp,
    val cellWidth: Dp,
    val cellHeight: Dp,
    /** The tile content-box aspect (WP4 §2.2 crop frame); the preview inset
     *  scales with the magnification, so preview and grid share this aspect. */
    val contentAspect: Float,
)

private fun BoxWithConstraintsScope.editorGeometry(
    gridSpec: GridSpec,
    measuredCell: Pair<Dp, Dp>?,
): EditorGeometry {
    val rows = gridSpec.L
    val cols = gridSpec.S
    // Prefer the size the grid actually measured (GridGeometryCache): the
    // formula below only approximates the grid chrome (it misses the top bar,
    // which depends on the device status-bar insets) and a wrong aspect makes
    // the preview crop the photo differently than the tile (UX2-E3). The
    // formula is the cold-start fallback.
    val cellW = measuredCell?.first
        ?: (maxWidth - ThemeTokens.gridGapDp * (cols + 1)) / cols.toFloat()
    val cellH = measuredCell?.second
        ?: (maxHeight - ThemeTokens.topBarRowDp - ThemeTokens.gridGapDp -
            ThemeTokens.gridGapDp * (rows - 1)) / rows.toFloat()
    val previewW = maxWidth / Tunables.editorPreviewWidthDivisor.toFloat()
    // UX2-E3: the grid publishes the measured FACE rect (the tagged node,
    // shadow ring excluded). The preview replicates that face, so the box
    // height is derived from the face aspect: the fixed ring subtracted from
    // an aspect-locked outer box would distort the preview face, and the
    // chrome/photo framing would then drift with the magnification at the
    // swapped angles (the caption strip enters the E3 comparison band at
    // 90/270).
    // DS2 §2.2: the tiles are flat — the preview face is the whole box, no
    // shadow ring to subtract.
    return EditorGeometry(
        previewWidth = previewW,
        previewHeight = previewW * (cellH / cellW),
        cellWidth = cellW,
        cellHeight = cellH,
        contentAspect = (cellW - ThemeTokens.tileContentInsetDp) /
            (cellH - ThemeTokens.tileContentInsetDp),
    )
}

@Composable
private fun PreviewRow(
    draft: EditorDraft,
    angle: Int,
    position: Int,
    geo: EditorGeometry,
    photoImporter: PhotoImporter,
    tiles: List<Tile>,
    gridSpec: GridSpec,
    availableWidth: Dp,
    selected: TileColor,
    onNameChange: (String) -> Unit,
    onTransformChange: (PhotoTransform) -> Unit,
    onPencilClick: () -> Unit,
    onMoveTo: (Int) -> Unit,
    onColorChange: (TileColor) -> Unit,
) {
    val previewTile = Tile(
        id = "preview",
        position = position - 1,
        name = draft.name,
        color = draft.color,
        photoPath = draft.photoRelPath,
        audioUri = draft.audioUri,
        audioDisplayName = draft.audioDisplayName,
        audioDurationMs = draft.audioDurationMs,
        startMs = draft.startMs,
        endMs = draft.endMs,
        photoTransform = draft.photoTransform,
    )
    // DS3 §3.1: all three elements share the row height — H = the preview
    // height; every width derives from H through the grid cell proportion.
    // DS5 §2.2: the position grid and the colour grid are separate rounded
    // cells with 6 dp gaps, so the total row width is a LINEAR function of H
    // (total(H) = slope * H + b); when it overflows the screen, H shrinks and
    // every proportion is kept.
    val cellAspect = geo.cellWidth / geo.cellHeight
    val rows = gridSpec.L
    val cols = gridSpec.S
    val gap = ThemeTokens.editorCellGridGapDp
    val blockGap = ThemeTokens.editorTightGapDp
    fun widthsAt(h: Dp): Dp {
        val cellH = (h - gap * (rows - 1)) / rows
        val square = (h - gap * (ThemeTokens.editorColorSlots - 1)) /
            ThemeTokens.editorColorSlots
        return h * cellAspect +
            (cellH * cellAspect * cols + gap * (cols - 1)) +
            (square * ThemeTokens.editorColorColumns +
                gap * (ThemeTokens.editorColorColumns - 1)) +
            blockGap * ThemeTokens.editorTightGapCount
    }
    val h0 = geo.previewHeight
    val total0 = widthsAt(h0)
    // Dp per 1 dp of height: the linear part of total(H) = slope * H + b.
    val slope = (widthsAt(h0 + 1.dp) - total0).value
    val hFit = (availableWidth - (total0 - h0 * slope)) / slope
    val rowHeight = minOf(geo.previewHeight, hFit)
    val previewWidth = rowHeight * cellAspect
    val palette = LocalPalette.current
    val cardShape = RoundedCornerShape(ThemeTokens.editorPreviewCardCornerDp)
    Row(verticalAlignment = Alignment.Top) {
        // ICON1 §3.2: the preview card — 20 dp rounding, the mockup's
        // top-down gradient fill and a 1 dp outline.
        Box(
            modifier = Modifier
                .width(previewWidth)
                .height(rowHeight)
                .clip(cardShape)
                .background(
                    Brush.verticalGradient(
                        listOf(palette.editorPreviewTop, palette.editorPreviewBottom),
                    ),
                    cardShape,
                )
                .border(
                    ThemeTokens.editorOutlineStrokeDp,
                    palette.editorPreviewOutline,
                    cardShape,
                ),
        ) {
            TileView(
                tile = previewTile,
                position = position,
                angle = angle,
                unavailable = false,
                photoImporter = photoImporter,
                playback = null,
                onTileTap = {},
                onTileLongTap = {},
                modifier = Modifier.fillMaxSize(),
                editing = true,
                onNameChange = onNameChange,
                onPencilClick = onPencilClick,
                onTransformChange = onTransformChange,
                // §3.2.1: the preview is a magnified grid tile — scale the
                // fixed-dp content inset with the magnification so the framing
                // crop matches the grid cell pixel-for-pixel at any L x S
                // (UX2-E3).
                contentInsetScale = previewWidth / geo.cellWidth,
            )
        }
        Spacer(modifier = Modifier.width(ThemeTokens.editorTightGapDp))
        PositionGrid(
            gridSpec = gridSpec,
            position = position,
            gridHeight = rowHeight,
            cellAspect = cellAspect,
            onMoveTo = onMoveTo,
        )
        Spacer(modifier = Modifier.width(ThemeTokens.editorTightGapDp))
        ColorGrid(
            selected = selected,
            gridHeight = rowHeight,
            onColorChange = onColorChange,
        )
    }
}

/**
 * DS5 §2.2: the colours — eight separate rounded squares in a 2 × 4 grid
 * (row 1 blue, violet; row 2 pink, teal; row 3 orange, green; row 4 grey, red)
 * with 6 dp gaps and 12 dp rounding, every square filled with its palette
 * colour ([ThemePalette.frameColor]). The selected square carries a centred
 * check (ICON1b §4: white on the dark palette via
 * [ThemePalette.editorColorCheckInk], [ThemeTokens.editorCheckTint] on the
 * light one) and a light outline.
 * The grid height equals the row height, so the squares stay square.
 */
@Composable
private fun ColorGrid(
    selected: TileColor,
    gridHeight: Dp,
    onColorChange: (TileColor) -> Unit,
) {
    val palette = LocalPalette.current
    val gap = ThemeTokens.editorCellGridGapDp
    val rows = ThemeTokens.editorColorSlots
    val cols = ThemeTokens.editorColorColumns
    val square = (gridHeight - gap * (rows - 1)) / rows
    val shape = RoundedCornerShape(ThemeTokens.editorColorCornerDp)
    Column(verticalArrangement = Arrangement.spacedBy(gap)) {
        for (r in 0 until rows) {
            Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                for (c in 0 until cols) {
                    val color = TileColor.entries[c * rows + r]
                    val fill = palette.frameColor(color)
                    val isSelected = selected == color
                    // Resolved here: the semantics lambda is not @Composable.
                    val description = stringResource(colorDescriptionRes(color))
                    val outline = if (isSelected) {
                        ThemeTokens.editorColorSelectedOutline
                    } else {
                        Color.Transparent
                    }
                    Box(
                        modifier = Modifier
                            .size(square)
                            .testTag("btn_color_${color.key}")
                            .semantics { contentDescription = description }
                            .clip(shape)
                            .background(fill, shape)
                            .border(ThemeTokens.editorOutlineStrokeDp, outline, shape)
                            .clickable { onColorChange(color) },
                        contentAlignment = Alignment.Center,
                    ) {
                        if (isSelected) {
                            Icon(
                                imageVector = Icons.Filled.Check,
                                contentDescription = null,
                                tint = palette.editorColorCheckInk
                                    ?: ThemeTokens.editorCheckTint(fill),
                                modifier = Modifier.size(
                                    ThemeTokens.editorColorCheckIconDp.coerceAtMost(
                                        square * ThemeTokens.editorColorCheckIconScale,
                                    ),
                                ),
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun colorDescriptionRes(color: TileColor): Int = when (color) {
    TileColor.BLUE -> R.string.editor_color_cd_blue
    TileColor.PINK -> R.string.editor_color_cd_pink
    TileColor.ORANGE -> R.string.editor_color_cd_orange
    TileColor.GREY -> R.string.editor_color_cd_grey
    TileColor.VIOLET -> R.string.editor_color_cd_violet
    TileColor.TEAL -> R.string.editor_color_cd_teal
    TileColor.GREEN -> R.string.editor_color_cd_green
    TileColor.RED -> R.string.editor_color_cd_red
}

/**
 * DS5 §2.2: the position — a grid of separate L × S buttons (2 × 5 on the
 * mockup) with 6 dp gaps, 8 dp rounding and a 1 dp outline; the cell
 * proportion equals the main screen's tile proportion and the grid height
 * equals the row height. The number is centred. ICON1 §3.2: every cell is
 * filled with [ThemePalette.editorCellFill] and outlined with
 * [ThemePalette.editorCellOutline]; the selected position gets the solid
 * [ThemePalette.editorCellSelectedFill] fill and the accent outline. A tap
 * moves the tile there (the activity applies
 * [io.github.alexolvin.partypad.domain.PositionMover]).
 */
@Composable
private fun PositionGrid(
    gridSpec: GridSpec,
    position: Int,
    gridHeight: Dp,
    cellAspect: Float,
    onMoveTo: (Int) -> Unit,
) {
    val rows = gridSpec.L
    val cols = gridSpec.S
    val gap = ThemeTokens.editorCellGridGapDp
    val cellH = (gridHeight - gap * (rows - 1)) / rows
    val cellW = cellH * cellAspect
    val shape = RoundedCornerShape(ThemeTokens.editorPositionCornerDp)
    val palette = LocalPalette.current
    val accent = palette.accent
    Column(verticalArrangement = Arrangement.spacedBy(gap)) {
        for (row in 0 until rows) {
            Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                for (col in 0 until cols) {
                    val index = gridSpec.tileIndexAt(row, col)
                    val current = index + 1 == position
                    Box(
                        modifier = Modifier
                            .width(cellW)
                            .height(cellH)
                            .testTag("poscell_${index + 1}")
                            .clip(shape)
                            .background(
                                if (current) {
                                    palette.editorCellSelectedFill
                                } else {
                                    palette.editorCellFill
                                },
                                shape,
                            )
                            .border(
                                ThemeTokens.editorOutlineStrokeDp,
                                if (current) accent else palette.editorCellOutline,
                                shape,
                            )
                            .clickable { onMoveTo(index + 1) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = (index + 1).toString(),
                            color = MaterialTheme.colorScheme.onSurface,
                            fontSize = ThemeTokens.editorSchemeNumberSp,
                        )
                    }
                }
            }
        }
    }
}

/** ICON1 §3.1: the 1 dp divider line between the screen bands. */
@Composable
private fun SectionDivider() {
    val palette = LocalPalette.current
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(ThemeTokens.editorDividerHeightDp)
            .background(palette.editorDivider),
    )
}

/** ICON1 §3.1: one full-width screen band (A–E). The band colour reaches the
 *  screen edges; the horizontal padding lives inside. [glow] paints the
 *  purple radial glow at the band's top-centre edge (band A only), [mid]
 *  selects the darker B/D band colour instead of A/C/E. */
@Composable
private fun EditorBand(
    mid: Boolean = false,
    glow: Boolean = false,
    content: @Composable () -> Unit,
) {
    val palette = LocalPalette.current
    val band = if (mid) palette.editorBandMid else palette.editorBandTop
    Box(modifier = Modifier.fillMaxWidth().background(band)) {
        if (glow) {
            Canvas(modifier = Modifier.matchParentSize()) {
                drawRect(
                    brush = Brush.radialGradient(
                        colors = listOf(palette.editorGlow, Color.Transparent),
                        center = Offset(size.width / Tunables.halfDivisor, 0f),
                        radius = size.width * ThemeTokens.editorGlowRadiusFraction,
                    ),
                )
            }
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = ThemeTokens.screenPaddingDp)
                .padding(vertical = ThemeTokens.editorTightGapDp),
        ) {
            content()
        }
    }
}

/** DS5 §2.4: the track row — the field (56 dp, 12 dp rounding,
 *  «нет трека» muted or the file name + the duration at its right) and the
 *  same-height «Выбрать» button. ICON1 §3.2: the field fill is the mockup's
 *  track-field colour and the button keeps the mockup's pick-button blue. */
@Composable
private fun TrackField(
    draft: EditorDraft,
    onPickAudio: () -> Unit,
) {
    val palette = LocalPalette.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(ThemeTokens.editorChipPadDp),
    ) {
        // ICON1 §3.2: the field fill is the mockup's track-field colour,
        // theme-aware in both palettes.
        Row(
            modifier = Modifier
                .weight(1f)
                .height(ThemeTokens.editorTrackFieldHeightDp)
                .testTag("track_field")
                .clip(RoundedCornerShape(ThemeTokens.editorFieldCornerDp))
                .background(palette.editorTrackFieldFill)
                .padding(horizontal = ThemeTokens.editorChipPadDp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = draft.audioDisplayName ?: stringResource(R.string.no_track),
                color = palette.fieldText,
                fontSize = ThemeTokens.editorFieldTextSp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.testTag("track_name"),
            )
            if (draft.audioDurationMs != null) {
                Text(
                    text = TimeCode(draft.audioDurationMs).format(),
                    color = palette.fieldText,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.testTag("track_duration"),
                )
            }
        }
        Box(
            modifier = Modifier
                .testTag("btn_audio_pick")
                .height(ThemeTokens.editorTrackFieldHeightDp)
                .clip(RoundedCornerShape(ThemeTokens.editorFieldCornerDp))
                .background(palette.editorPickFill)
                .clickable(onClick = onPickAudio)
                .padding(horizontal = ThemeTokens.editorSectionGapDp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = stringResource(R.string.editor_browse),
                color = palette.editorPickInk,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

/**
 * DS5 §2.6 / UX12 §1: the boundary buttons — six EQUAL outlined buttons across
 * the full width (56 dp high, 8 dp gaps, «‹ ^ › ‹ ^ ›»), the «Начало» label
 * centred under the left triple and «Конец» under the right one. The two «^»
 * (UX12 §1) jump the boundary to the current playback position: disabled until
 * playback has occurred since the editor opened ([hasPlayback]), and disabled
 * again when the position would break the clip order — the existing
 * [Tunables.minClipMs] rule (Start ≤ End − minClip, End ≥ Start + minClip, the
 * same bound [WaveformGeometry] clamps the handles to). ICON1 §2: the labels
 * use [TimeCode.formatTenths] — `M:SS.d` with the tenths digit ALWAYS present,
 * so the 0.1 s nudge step is visible at every value («0:00.0», «0:20.0»).
 */
@Composable
private fun BoundaryRow(
    startMs: Long,
    endMs: Long,
    targetMs: Long,
    hasPlayback: Boolean,
    onWaveformAction: (WaveformAction) -> Unit,
) {
    val gap = ThemeTokens.editorNudgePairGapDp
    // UX12 §1.4: a «^» whose position would violate the clip order is
    // disabled — the same comparison the handle clamps encode.
    val startSetEnabled = hasPlayback && targetMs <= endMs - Tunables.minClipMs
    val endSetEnabled = hasPlayback && targetMs >= startMs + Tunables.minClipMs
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("editor_boundary_row"),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(gap),
        ) {
            BoundaryButton(
                tag = "btn_nudge_start_minus",
                icon = Icons.Filled.KeyboardArrowLeft,
                description = stringResource(R.string.editor_waveform_start_minus),
                modifier = Modifier.weight(1f),
                onClick = { onWaveformAction(WaveformAction.Nudge(WaveformHandle.START, -1)) },
            )
            BoundaryButton(
                tag = "btn_set_start_to_position",
                icon = Icons.Filled.KeyboardArrowUp,
                description = stringResource(R.string.editor_waveform_start_set),
                modifier = Modifier.weight(1f),
                enabled = startSetEnabled,
                onClick = { onWaveformAction(WaveformAction.SetStartToPosition) },
            )
            BoundaryButton(
                tag = "btn_nudge_start_plus",
                icon = Icons.Filled.KeyboardArrowRight,
                description = stringResource(R.string.editor_waveform_start_plus),
                modifier = Modifier.weight(1f),
                onClick = { onWaveformAction(WaveformAction.Nudge(WaveformHandle.START, 1)) },
            )
            BoundaryButton(
                tag = "btn_nudge_end_minus",
                icon = Icons.Filled.KeyboardArrowLeft,
                description = stringResource(R.string.editor_waveform_end_minus),
                modifier = Modifier.weight(1f),
                onClick = { onWaveformAction(WaveformAction.Nudge(WaveformHandle.END, -1)) },
            )
            BoundaryButton(
                tag = "btn_set_end_to_position",
                icon = Icons.Filled.KeyboardArrowUp,
                description = stringResource(R.string.editor_waveform_end_set),
                modifier = Modifier.weight(1f),
                enabled = endSetEnabled,
                onClick = { onWaveformAction(WaveformAction.SetEndToPosition) },
            )
            BoundaryButton(
                tag = "btn_nudge_end_plus",
                icon = Icons.Filled.KeyboardArrowRight,
                description = stringResource(R.string.editor_waveform_end_plus),
                modifier = Modifier.weight(1f),
                onClick = { onWaveformAction(WaveformAction.Nudge(WaveformHandle.END, 1)) },
            )
        }
        Spacer(modifier = Modifier.height(gap))
        // UX7 §2: the «Начало»/«Конец» words are gone — the values stand alone,
        // and the DURATION (End − Start, both quantized to the tenths the labels
        // display, so the difference always matches the two labels) sits between
        // them: bold, the same size, the theme text colour.
        Row(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = TimeCode(startMs).formatTenths(),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall,
                maxLines = 1,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .weight(1f)
                    .testTag("waveform_start_time"),
            )
            Text(
                text = TimeCode(
                    TimeCode(endMs).quantizedMs() - TimeCode(startMs).quantizedMs(),
                ).formatTenths(),
                color = MaterialTheme.colorScheme.onSurface,
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                textAlign = TextAlign.Center,
                modifier = Modifier.testTag("waveform_duration"),
            )
            Text(
                text = TimeCode(endMs).formatTenths(),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall,
                maxLines = 1,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .weight(1f)
                    .testTag("waveform_end_time"),
            )
        }
    }
}

@Composable
private fun BoundaryButton(
    tag: String,
    icon: ImageVector,
    description: String,
    modifier: Modifier = Modifier,
    /** UX12 §1: the «^» buttons disable until playback exists / the order
     *  allows the jump; a disabled button keeps its place and dims the glyph. */
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val palette = LocalPalette.current
    val shape = RoundedCornerShape(ThemeTokens.editorFieldCornerDp)
    Box(
        modifier = modifier
            .testTag(tag)
            .height(ThemeTokens.editorNudgeButtonHeightDp)
            .clip(shape)
            .background(palette.editorBandMid, shape)
            .border(
                ThemeTokens.editorOutlineStrokeDp,
                palette.editorBoundaryOutline,
                shape,
            )
            .clickable(enabled = enabled, onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (enabled) palette.onSurface else palette.onSurfaceVariant,
            modifier = Modifier.size(ThemeTokens.editorIconButtonGlyphDp),
        )
    }
}

/**
 * DS5 §2.7 / UX8 §3: the playback row — ONE outlined 56 dp card (matching the
 * Browse button) holding five evenly spread icons: «С начала» (▏▶),
 * «С указателя» (play_arrow), «Последние 4 с» (▶▕), «Стоп» and «Сбросить»
 * (restart_alt). Each carries a contentDescription and a long-press tooltip
 * with the same text; the button that started the running preview is tinted
 * with the accent, the rest stay onSurface. The separate «Сбросить» gap is
 * gone — all five are equal.
 */
@Composable
private fun PlaybackRow(
    playing: Boolean,
    playingSource: PreviewSource?,
    onWaveformAction: (WaveformAction) -> Unit,
) {
    // ICON1 §3.2: ONE card holds the five icons evenly — the mockup's fill and
    // outline; the playing button is tinted with the accent, the rest stay
    // onSurface.
    val palette = LocalPalette.current
    val shape = RoundedCornerShape(ThemeTokens.editorFieldCornerDp)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(ThemeTokens.editorPlaybackCardHeightDp)
            .testTag("editor_playback_row")
            .clip(shape)
            .background(palette.editorCardFill, shape)
            .border(
                ThemeTokens.editorOutlineStrokeDp,
                palette.editorCardOutline,
                shape,
            ),
    ) {
        Row(modifier = Modifier.fillMaxSize()) {
            // The weight must sit on the Row's direct child; TooltipBox takes
            // no modifier parameter, so each icon gets a weighted slot Box.
            Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                PlaybackIconButton(
                    tag = "btn_play_from_start",
                    iconVector = null,
                    iconRes = R.drawable.ic_editor_play_from_start,
                    description = stringResource(R.string.editor_pb_from_start),
                    active = playing && playingSource == PreviewSource.FROM_START,
                    modifier = Modifier.fillMaxSize(),
                    onClick = { onWaveformAction(WaveformAction.PlayFromStart) },
                )
            }
            Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                PlaybackIconButton(
                    tag = "btn_play_from_pointer",
                    iconVector = Icons.Filled.PlayArrow,
                    iconRes = 0,
                    description = stringResource(R.string.editor_pb_from_pointer),
                    active = playing && playingSource == PreviewSource.FROM_POINTER,
                    modifier = Modifier.fillMaxSize(),
                    onClick = { onWaveformAction(WaveformAction.PlayFromPointer) },
                )
            }
            Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                PlaybackIconButton(
                    tag = "btn_play_last4s",
                    iconVector = null,
                    iconRes = R.drawable.ic_editor_play_last4s,
                    description = stringResource(R.string.editor_pb_last4s),
                    active = playing && playingSource == PreviewSource.LAST4,
                    modifier = Modifier.fillMaxSize(),
                    onClick = { onWaveformAction(WaveformAction.PlayLast4s) },
                )
            }
            Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                PlaybackIconButton(
                    tag = "btn_play_stop",
                    iconVector = Icons.Filled.Stop,
                    iconRes = 0,
                    description = stringResource(R.string.editor_pb_stop),
                    active = false,
                    modifier = Modifier.fillMaxSize(),
                    onClick = { onWaveformAction(WaveformAction.StopPreview) },
                )
            }
            Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                PlaybackIconButton(
                    tag = "btn_reset_clip",
                    iconVector = Icons.Filled.RestartAlt,
                    iconRes = 0,
                    description = stringResource(R.string.editor_pb_reset),
                    active = false,
                    modifier = Modifier.fillMaxSize(),
                    onClick = { onWaveformAction(WaveformAction.ResetClip) },
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PlaybackIconButton(
    tag: String,
    iconVector: ImageVector?,
    iconRes: Int,
    description: String,
    active: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val palette = LocalPalette.current
    val tint = if (active) palette.accent else palette.onSurface
    TooltipBox(
        positionProvider = TooltipDefaults.rememberPlainTooltipPositionProvider(),
        state = rememberTooltipState(),
        tooltip = { PlainTooltip { Text(description) } },
    ) {
        Box(
            modifier = modifier
                // DS5 §2.7: the touch target is the whole card-height strip,
                // not just the glyph — five equal ≥ 48 dp buttons in one card.
                .fillMaxHeight()
                .testTag(tag)
                .clickable(onClick = onClick)
                .semantics { contentDescription = description },
            contentAlignment = Alignment.Center,
        ) {
            if (iconVector != null) {
                Icon(
                    imageVector = iconVector,
                    contentDescription = null,
                    tint = tint,
                    modifier = Modifier.size(ThemeTokens.editorPlaybackIconDp),
                )
            } else {
                Icon(
                    painter = painterResource(iconRes),
                    contentDescription = null,
                    tint = tint,
                    modifier = Modifier.size(ThemeTokens.editorPlaybackIconDp),
                )
            }
        }
    }
}

/**
 * DS3 §3.6: the three regulators in ONE row — «Нарастание» 0–1 s, «Громкость»
 * −5…+10 dB (UX7 §4), «Затухание» 0–5 s; each is slightly under a third of the row width
 * (8 dp gaps). The label sits above the track; every change is persisted by
 * the activity on release (instant-save, §3.1.2 — no Save button).
 */
/** ICON1b §2: the gain value text — the minus sign is U+2212 (the mockup's
 *  «+» partner), not the ASCII hyphen the string resource formats. */
@Composable
private fun gainValueText(gainDbX10: Int): String =
    if (gainDbX10 == Tunables.gainDefaultDbX10) {
        stringResource(R.string.editor_gain_value_zero)
    } else {
        stringResource(
            R.string.editor_gain_value,
            gainDbX10 / Tunables.gainDbX10PerDb.toFloat(),
        ).replace('-', MINUS_SIGN)
    }

private val MINUS_SIGN = '\u2212'

@Composable
private fun ParamSliderColumns(
    draft: EditorDraft,
    onFadeInChange: (Int) -> Unit,
    onFadeOutChange: (Int) -> Unit,
    onGainChange: (Int) -> Unit,
) {
    // UX7 §3: the volume regulator snaps to 0 dB inside ±0.5 dB
    // ([GainSnap]) and fires ONE haptic tick on ENTERING the zone (the state
    // tracks the raw finger value, so re-snapping inside the zone is silent).
    val haptics: HapticFeedback = LocalHapticFeedback.current
    var inZeroZone by remember { mutableStateOf(false) }
    Row(horizontalArrangement = Arrangement.spacedBy(ThemeTokens.editorTightGapDp)) {
        ParamRegulator(
            label = stringResource(R.string.editor_fade_in),
            valueText = stringResource(
                R.string.editor_fade_value,
                draft.fadeInMs / Tunables.msPerSecond.toFloat(),
            ),
            longestValueTexts = listOf(
                stringResource(
                    R.string.editor_fade_value,
                    Tunables.fadeInMinMs / Tunables.msPerSecond.toFloat(),
                ),
                stringResource(
                    R.string.editor_fade_value,
                    Tunables.fadeInMaxMs / Tunables.msPerSecond.toFloat(),
                ),
            ),
            value = draft.fadeInMs.toFloat(),
            valueRange = Tunables.fadeInMinMs.toFloat()..Tunables.fadeInMaxMs.toFloat(),
            steps =
                (Tunables.fadeInMaxMs - Tunables.fadeInMinMs) / Tunables.fadeInStepMs - 1,
            testTag = "slider_fade_in",
            modifier = Modifier.weight(1f),
            onValueChange = { onFadeInChange(it.toInt()) },
        )
        ParamRegulator(
            label = stringResource(R.string.editor_volume),
            valueText = gainValueText(draft.gainDbX10),
            longestValueTexts = listOf(
                gainValueText(Tunables.gainMinDbX10),
                gainValueText(Tunables.gainMaxDbX10),
                gainValueText(Tunables.gainDefaultDbX10),
            ),
            value = draft.gainDbX10.toFloat(),
            valueRange = Tunables.gainMinDbX10.toFloat()..Tunables.gainMaxDbX10.toFloat(),
            steps =
                (Tunables.gainMaxDbX10 - Tunables.gainMinDbX10) / Tunables.gainStepDbX10 - 1,
            testTag = "slider_gain",
            modifier = Modifier.weight(1f),
            onValueChange = { raw ->
                val rawX10 = raw.toInt()
                val inZone = GainSnap.inZeroZone(rawX10)
                if (inZone && !inZeroZone) {
                    // UX7 §3: ONE short tick on ENTERING the zero zone — the
                    // Compose HapticFeedbackType.KeyboardTap maps to the
                    // platform's short KEYBOARD_TAP vibration (the task's
                    // «короткий тактильный отклик» via LocalHapticFeedback).
                    haptics.performHapticFeedback(HapticFeedbackType.KeyboardTap)
                }
                inZeroZone = inZone
                onGainChange(GainSnap.snapDbX10(rawX10))
            },
        )
        ParamRegulator(
            label = stringResource(R.string.editor_fade_out),
            valueText = stringResource(
                R.string.editor_fade_value,
                draft.fadeOutMs / Tunables.msPerSecond.toFloat(),
            ),
            longestValueTexts = listOf(
                stringResource(
                    R.string.editor_fade_value,
                    Tunables.fadeOutMinMs / Tunables.msPerSecond.toFloat(),
                ),
                stringResource(
                    R.string.editor_fade_value,
                    Tunables.fadeOutMaxMs / Tunables.msPerSecond.toFloat(),
                ),
            ),
            value = draft.fadeOutMs.toFloat(),
            valueRange = Tunables.fadeOutMinMs.toFloat()..Tunables.fadeOutMaxMs.toFloat(),
            steps =
                (Tunables.fadeOutMaxMs - Tunables.fadeOutMinMs) / Tunables.fadeOutStepMs - 1,
            testTag = "slider_fade_out",
            modifier = Modifier.weight(1f),
            onValueChange = { onFadeOutChange(it.toInt()) },
        )
    }
}

/**
 * DS3 §3.6 / ICON1 §3.3: one regulator — the label above, a
 * [ThemeTokens.editorRegulatorTrackHeightDp] high track that is ONE uniform
 * ROUNDED RECTANGLE ([ThemeTokens.editorRegulatorTrackCornerDp] corners,
 * [ThemePalette.editorSliderInactive]; UX7 §3 removed the filled accent part)
 * and a DARK thumb INSIDE the track
 * carrying the current value centred (14 sp light ink, contrast ≥ 4.5:1).
 * ICON1b §2: the thumb width = the widest value text of the range
 * ([longestValueTexts], measured) + [ThemeTokens.editorRegulatorThumbPadDp]
 * on each side — one width for all positions, so the thumb never jumps;
 * height = track − 2 × inset. At both extremes the thumb stays inside the
 * track with the [ThemeTokens.editorRegulatorThumbInsetDp] gap left visible.
 * The whole track height is the touch zone: a press or drag anywhere maps the
 * finger x to the value, snapped to the step grid.
 */
@Composable
private fun ParamRegulator(
    label: String,
    valueText: String,
    longestValueTexts: List<String>,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    steps: Int,
    testTag: String,
    modifier: Modifier = Modifier,
    onValueChange: (Float) -> Unit,
) {
    val palette = LocalPalette.current
    val density = LocalDensity.current
    val onValueState = rememberUpdatedState(onValueChange)
    val textMeasurer = rememberTextMeasurer()
    Column(modifier = modifier) {
        Text(
            text = label,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(modifier = Modifier.height(ThemeTokens.editorRegulatorLabelGapDp))
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .height(ThemeTokens.editorRegulatorTrackHeightDp)
                .testTag(testTag),
        ) {
            val trackW = maxWidth
            // ICON1b §2: one width per slider — the widest value text of the
            // range + the pad on each side, measured with the same font size
            // as the value Text; constant across positions (no jumping).
            // One style object shared by the value Text and the measurer: a
            // bare TextStyle() here measured ~1 px/char narrower than the
            // Text's effective style (which fills unspecified fields from
            // LocalTextStyle), so the thumb came out ~7 px short of
            // text + 2×8 dp. Every width-relevant field is concrete, so the
            // merge in Text cannot change the layout width.
            val lts = LocalTextStyle.current
            val valueStyle = TextStyle(
                fontFamily = lts.fontFamily ?: FontFamily.Default,
                fontSize = ThemeTokens.editorRegulatorValueSp,
                fontWeight = lts.fontWeight ?: FontWeight.Normal,
                letterSpacing = lts.letterSpacing.takeUnless {
                    it == TextUnit.Unspecified
                } ?: 0.em,
            )
            val thumbWpx = remember(longestValueTexts, valueStyle) {
                with(density) {
                    val widest = longestValueTexts.maxOf {
                        textMeasurer.measure(it, valueStyle).size.width.toFloat()
                    }
                    widest + ThemeTokens.editorRegulatorThumbPadDp.toPx() *
                        ThemeTokens.editorRegulatorThumbPadSides
                }
            }
            val thumbW = with(density) { thumbWpx.toDp() }
            val thumbH = ThemeTokens.editorRegulatorThumbHeightDp
            val inset = ThemeTokens.editorRegulatorThumbInsetDp
            val span = valueRange.endInclusive - valueRange.start
            val frac = ((value - valueRange.start) / span).coerceIn(0f, 1f)
            // ICON1 §3.3: the thumb travels between the two insets, so at both
            // extremes a narrow strip of the track stays visible.
            val travel = trackW - thumbW - inset * ThemeTokens.editorRegulatorInsetSides
            val thumbX = inset + travel * frac
            // The gesture lives on the Canvas: the thumb carries no pointer
            // input, so a touch anywhere on the track reaches it. BoxWithConstraintsScope's
            // maxWidth is captured here — PointerInputScope cannot see it.
            Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(valueRange, steps, testTag, trackW, thumbWpx) {
                        val trackWpx = with(density) { trackW.toPx() }
                        val insetPx = with(density) {
                            ThemeTokens.editorRegulatorThumbInsetDp.toPx()
                        }
                        /** Finger at [xPx] → the value under it, snapped to a step. */
                        fun mapXToValue(xPx: Float): Float {
                            val travel = trackWpx - thumbWpx -
                                insetPx * ThemeTokens.editorRegulatorInsetSides
                            if (travel <= 0f) return valueRange.start
                            val left = insetPx + thumbWpx / Tunables.halfDivisor
                            val cx = xPx.coerceIn(left, trackWpx - left)
                            val frac = (cx - left) / travel
                            val raw = valueRange.start +
                                frac * (valueRange.endInclusive - valueRange.start)
                            val stepSize =
                                (valueRange.endInclusive - valueRange.start) / (steps + 1)
                            val snapped = valueRange.start +
                                ((raw - valueRange.start) / stepSize).roundToInt() * stepSize
                            return snapped.coerceIn(valueRange.start, valueRange.endInclusive)
                        }
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            onValueState.value(mapXToValue(down.position.x))
                            down.consume()
                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.pressed } ?: break
                                onValueState.value(mapXToValue(change.position.x))
                                change.consume()
                            }
                        }
                    },
            ) {
                val r = ThemeTokens.editorRegulatorTrackCornerDp.toPx()
                // UX7 §3: the filled (accent) part of the track is gone — all
                // three regulators draw ONE uniform rounded rectangle in both
                // themes; the dark thumb carries the value.
                drawRoundRect(
                    color = palette.editorSliderInactive,
                    cornerRadius = CornerRadius(r, r),
                )
            }
            // ICON1 §3.3: the dark thumb inside the track — the light value
            // text on it keeps ≥ 4.5:1 in both themes.
            Box(
                modifier = Modifier
                    .offset(x = thumbX, y = inset)
                    .width(thumbW)
                    .height(thumbH)
                    .clip(RoundedCornerShape(ThemeTokens.editorRegulatorThumbCornerDp))
                    .background(palette.editorSliderThumb)
                    .testTag("${testTag}_thumb"),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = valueText,
                    color = palette.editorSliderValueInk,
                    style = valueStyle,
                    maxLines = 1,
                )
            }
        }
    }
}

/** UX12 §2: the frequency label under each slider — the task's 60/230/910/4K/14K. */
private fun eqFreqLabel(hz: Int): String =
    if (hz >= Tunables.freqKiloHz) "${hz / Tunables.freqKiloHz}K" else hz.toString()

/**
 * UX12 §2: the five-band parametric equalizer — the scale column (+12 / 0 /
 * −12) at the left, the five vertical sliders at the right, the frequency
 * labels under the tracks. Each slider: a thin rounded track, the accent fill
 * from the track bottom up to the thumb, and a ROUND thumb whose diameter is
 * the height of the frequency-label row (measured at composition with the same
 * style the labels render with; the UX12 report carries the dp value). Every
 * change goes through [onEqChange] — the activity clamps to ±12 dB, persists
 * the EQ group and retargets the live processor (the UX8 path).
 */
@Composable
private fun EqPanel(
    eqDbX10: List<Int>,
    onEqChange: (Int, Int) -> Unit,
) {
    val labelStyle = MaterialTheme.typography.bodySmall
    val freqLabels = Tunables.eqBandFreqsHz.map(::eqFreqLabel)
    val textMeasurer = rememberTextMeasurer()
    val density = LocalDensity.current
    // The thumb diameter = the frequency-label row height (task §2: «движок
    // круглый… диаметр — по высоте строки подписи частот»).
    val thumbDp = remember(freqLabels, labelStyle) {
        with(density) {
            freqLabels.maxOf { label ->
                textMeasurer.measure(label, labelStyle).size.height.toFloat()
            }.toDp()
        }
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("editor_eq_panel"),
        verticalAlignment = Alignment.Top,
    ) {
        // The scale: +12 at the track top, 0 at its middle, −12 at its bottom.
        Column(
            modifier = Modifier
                .width(ThemeTokens.editorEqScaleWidthDp)
                .height(ThemeTokens.editorEqTrackHeightDp),
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "+12",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = labelStyle,
                maxLines = 1,
            )
            Text(
                text = "0",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = labelStyle,
                maxLines = 1,
            )
            Text(
                text = "${MINUS_SIGN}12",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = labelStyle,
                maxLines = 1,
            )
        }
        Spacer(Modifier.width(ThemeTokens.editorEqScaleGapDp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(ThemeTokens.editorEqBandGapDp),
        ) {
            Tunables.eqBandFreqsHz.forEachIndexed { band, hz ->
                EqBandSlider(
                    valueDbX10 = eqDbX10.getOrElse(band) { Tunables.eqDefaultDbX10 },
                    label = freqLabels[band],
                    testTag = "eq_slider_$band",
                    thumbDp = thumbDp,
                    modifier = Modifier.weight(1f),
                    onValueChange = { onEqChange(band, it) },
                )
            }
        }
    }
}

/**
 * UX12 §2: one EQ band — the thin vertical track with the accent fill from its
 * bottom up to the round thumb. A tap or drag anywhere on the column maps the
 * finger y to the value (top = +12 dB, bottom = −12 dB), snapped to the 0.5 dB
 * step grid; inside ±0.5 dB the value snaps to 0 with ONE haptic tick on
 * ENTERING the zone — the volume regulator's rule ([GainSnap], UX7 §3) applied
 * per band (the zone state is per slider instance).
 */
@Composable
private fun EqBandSlider(
    valueDbX10: Int,
    label: String,
    testTag: String,
    thumbDp: Dp,
    modifier: Modifier = Modifier,
    onValueChange: (Int) -> Unit,
) {
    val palette = LocalPalette.current
    val haptics: HapticFeedback = LocalHapticFeedback.current
    var inZeroZone by remember { mutableStateOf(false) }
    // The gesture closure must not freeze the first composition's values.
    val currentValue by rememberUpdatedState(valueDbX10)
    val onValueState = rememberUpdatedState(onValueChange)
    val description = stringResource(
        R.string.editor_eq_band,
        label,
        valueDbX10 / Tunables.eqDbX10PerDb.toFloat(),
    )
    val trackHeightPx = with(LocalDensity.current) {
        ThemeTokens.editorEqTrackHeightDp.toPx()
    }

    fun applyY(y: Float) {
        val t = (1f - y / trackHeightPx).coerceIn(0f, 1f)
        val raw = Tunables.eqMinDbX10 + t * (Tunables.eqMaxDbX10 - Tunables.eqMinDbX10)
        val stepped = (raw / Tunables.eqStepDbX10).roundToInt() * Tunables.eqStepDbX10
        val inZone = GainSnap.inZeroZone(stepped)
        if (inZone && !inZeroZone) {
            haptics.performHapticFeedback(HapticFeedbackType.KeyboardTap)
        }
        inZeroZone = inZone
        val snapped = GainSnap.snapDbX10(stepped)
        if (snapped != currentValue) onValueState.value(snapped)
    }

    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(ThemeTokens.editorEqTrackHeightDp)
                .testTag(testTag)
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        applyY(down.position.y)
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.pressed } ?: break
                            applyY(change.position.y)
                            change.consume()
                        }
                    }
                }
                .semantics { contentDescription = description },
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val trackW = ThemeTokens.editorEqTrackWidthDp.toPx()
                val corner = ThemeTokens.editorEqTrackCornerDp.toPx()
                val cx = size.width * HALF_F
                val span = (Tunables.eqMaxDbX10 - Tunables.eqMinDbX10).toFloat()
                val t = ((currentValue - Tunables.eqMinDbX10) / span).coerceIn(0f, 1f)
                val thumbR = thumbDp.toPx() * HALF_F
                // The thumb centre stays inside the canvas, so the round thumb
                // is never half-cut at the ±12 dB extremes.
                val thumbCy = (size.height - t * size.height).coerceIn(
                    thumbR, size.height - thumbR,
                )
                // The thin track.
                drawRoundRect(
                    color = palette.editorSliderInactive,
                    topLeft = Offset(cx - trackW * HALF_F, 0f),
                    size = Size(trackW, size.height),
                    cornerRadius = CornerRadius(corner, corner),
                )
                // The accent fill: from the track bottom up to the thumb.
                drawRoundRect(
                    color = palette.accent,
                    topLeft = Offset(cx - trackW * HALF_F, thumbCy),
                    size = Size(trackW, size.height - thumbCy),
                    cornerRadius = CornerRadius(corner, corner),
                )
                // The round thumb (the mockup's elongated one is not used).
                drawCircle(
                    color = palette.editorEqThumb,
                    radius = thumbDp.toPx() * HALF_F,
                    center = Offset(cx, thumbCy),
                )
            }
        }
        Spacer(Modifier.height(ThemeTokens.editorEqLabelGapDp))
        Text(
            text = label,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall,
            maxLines = 1,
        )
    }
}

/**
 * DS2 §3.8: which playback button started the running editor preview — the
 * button it names is filled with the accent while the preview plays.
 */
enum class PreviewSource { FROM_START, FROM_POINTER, LAST4 }

/** §3.3.1: the photo bottom sheet — two large tiles (camera / gallery) and the
 *  delete item only when a photo is bound. No new permissions (E7). */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun PhotoSheet(
    draft: EditorDraft,
    onDismissSheet: () -> Unit,
    onTakePhoto: () -> Unit,
    onChoosePhoto: () -> Unit,
    onCropPhoto: () -> Unit,
    onRemovePhoto: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismissSheet) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = ThemeTokens.screenPaddingDp)
                .padding(bottom = ThemeTokens.screenPaddingDp),
            verticalArrangement = Arrangement.spacedBy(ThemeTokens.editorSectionGapDp),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(ThemeTokens.editorSectionGapDp)) {
                SheetTile(
                    tag = "btn_photo_take",
                    icon = Icons.Filled.PhotoCamera,
                    label = stringResource(R.string.editor_sheet_camera),
                    onClick = onTakePhoto,
                    modifier = Modifier.weight(1f),
                )
                SheetTile(
                    tag = "btn_photo_choose",
                    icon = Icons.Filled.PhotoLibrary,
                    label = stringResource(R.string.editor_sheet_gallery),
                    onClick = onChoosePhoto,
                    modifier = Modifier.weight(1f),
                )
            }
            if (draft.photoRelPath != null) {
                // WP4 §2.2: «Повторный вход: карандаш → Кадрировать».
                OutlinedButton(
                    onClick = onCropPhoto,
                    modifier = Modifier.fillMaxWidth().testTag("btn_photo_crop"),
                ) {
                    Text(stringResource(R.string.crop_title))
                }
                OutlinedButton(
                    onClick = onRemovePhoto,
                    modifier = Modifier.fillMaxWidth().testTag("btn_photo_delete"),
                ) {
                    Text(stringResource(R.string.editor_photo_delete))
                }
            }
        }
    }
}

@Composable
private fun SheetTile(
    tag: String,
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .height(ThemeTokens.editorSheetTileHeightDp)
            .testTag(tag)
            .clip(RoundedCornerShape(ThemeTokens.tileCornerRadiusDp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .clickable(onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.size(ThemeTokens.editorSheetIconDp),
        )
        Spacer(modifier = Modifier.height(ThemeTokens.editorChipPadDp))
        Text(
            text = label,
            color = MaterialTheme.colorScheme.onSurface,
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}