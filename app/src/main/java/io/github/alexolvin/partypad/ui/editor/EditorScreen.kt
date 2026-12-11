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
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.KeyboardArrowLeft
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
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
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.alexolvin.partypad.R
import io.github.alexolvin.partypad.config.ThemeTokens
import io.github.alexolvin.partypad.config.Tunables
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
) {
    // The outer box is finite (no scroll inside it) so the preview geometry can
    // be derived from the real window size; the content below scrolls. The bars
    // padding lives on the scrolling content, NOT on the constraint scope: the
    // grid paints edge-to-edge, so the preview aspect must mirror the grid's
    // FULL-window cell aspect (§3.2.1).
    // DS1 §2.10: the settings background follows the main screen (§1.3) —
    // flat #F7F7F9 light, the vertical gradient dark — not the plain surface.
    val palette = LocalPalette.current
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(palette.screenBgTop, palette.screenBgBottom),
                ),
            ),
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
        Column(
            modifier = Modifier
                .fillMaxSize()
                .systemBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = ThemeTokens.screenPaddingDp),
            verticalArrangement = Arrangement.spacedBy(ThemeTokens.editorSectionGapDp),
        ) {
            // DS2 §3.1: the title on one 56 dp row directly below the status
            // bar — the same rhythm as the main screen's top bar (§2.1).
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(ThemeTokens.topBarRowDp)
                    .testTag("editor_title"),
                contentAlignment = Alignment.CenterStart,
            ) {
                Text(
                    text = stringResource(R.string.editor_title),
                    style = MaterialTheme.typography.titleLarge.copy(
                        fontSize = ThemeTokens.editorTitleSp,
                    ),
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
            // UX6 §3 row 1: the preview left, the field miniature right of it —
            // the map scales to the preview height, tops aligned, the whole
            // L x S field visible.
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
            SectionDivider()
            TrackField(draft = draft, onPickAudio = onPickAudio)
            SectionDivider()
            // DS2 §3.6: waveform → boundary buttons → playback buttons →
            // sliders, one block per step.
            if (waveform != null && waveform.durationMs > 0) {
                WaveformBlock(waveform, onWaveformAction)
            } else {
                Text(
                    text = stringResource(R.string.editor_waveform_unavailable),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            BoundaryRow(
                startMs = waveform?.startMs ?: draft.startMs ?: 0L,
                endMs = waveform?.endMs ?: draft.endMs ?: 0L,
                onWaveformAction = onWaveformAction,
            )
            SectionDivider()
            PlaybackRow(
                playing = waveform?.previewPlaying == true,
                playingSource = playingSource,
                onWaveformAction = onWaveformAction,
            )
            SectionDivider()
            ParamSliderColumns(draft, onFadeInChange, onFadeOutChange, onGainChange)
            SectionDivider()
            // DS4 §5.2: the second feedback location — the «Написать
            // разработчику» settings row (§3) is the first.
            FeedbackLink()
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
    // height; every width derives from H through the grid cell proportion
    // (preview — the tile proportion, tables — their cells). When the sum with
    // the 16 dp side paddings and the 8 dp gaps overflows the screen, H
    // shrinks and every proportion is kept.
    val cellAspect = geo.cellWidth / geo.cellHeight
    val rows = gridSpec.L
    val cols = gridSpec.S
    val widthPerHeight = cellAspect * (1f + cols / rows.toFloat()) +
        ThemeTokens.editorColorColumns.toFloat() /
        ThemeTokens.editorColorSlots.toFloat()
    val hFit =
        (availableWidth - ThemeTokens.editorTightGapDp * ThemeTokens.editorTightGapCount) /
            widthPerHeight
    val rowHeight = minOf(geo.previewHeight, hFit)
    val previewWidth = rowHeight * cellAspect
    Row(verticalAlignment = Alignment.Top) {
        TileView(
            tile = previewTile,
            position = position,
            angle = angle,
            unavailable = false,
            photoImporter = photoImporter,
            playback = null,
            onTileTap = {},
            onTileLongTap = {},
            modifier = Modifier.width(previewWidth).height(rowHeight),
            editing = true,
            onNameChange = onNameChange,
            onPencilClick = onPencilClick,
            onTransformChange = onTransformChange,
            // §3.2.1: the preview is a magnified grid tile — scale the fixed-dp
            // content inset with the magnification so the framing crop matches
            // the grid cell pixel-for-pixel at any L x S (UX2-E3).
            contentInsetScale = previewWidth / geo.cellWidth,
        )
        Spacer(modifier = Modifier.width(ThemeTokens.editorTightGapDp))
        SchemeTable(
            gridSpec = gridSpec,
            position = position,
            tableHeight = rowHeight,
            cellAspect = cellAspect,
            onMoveTo = onMoveTo,
        )
        Spacer(modifier = Modifier.width(ThemeTokens.editorTightGapDp))
        ColorTable(
            selected = selected,
            tableHeight = rowHeight,
            onColorChange = onColorChange,
        )
    }
}

/**
 * DS3 §3.3: the colours — the same shared-border table as the position
 * scheme: 2 columns × 4 rows of square cells, column-major like the DS2 grid
 * (column 1 blue, pink, orange, grey; column 2 violet, teal, green, red),
 * every cell filled with its palette colour ([ThemePalette.frameColor]). The
 * selected cell carries a centred check — white on dark fills, dark on light
 * ones ([ThemeTokens.editorCheckTint], contrast ≥ 3:1). The table height
 * equals the row height, so the cells stay square.
 */
@Composable
private fun ColorTable(
    selected: TileColor,
    tableHeight: Dp,
    onColorChange: (TileColor) -> Unit,
) {
    val cell = tableHeight / ThemeTokens.editorColorSlots
    val tableW = cell * ThemeTokens.editorColorColumns
    val lineColor = MaterialTheme.colorScheme.outline
    val corner = RoundedCornerShape(ThemeTokens.editorTableCornerDp)
    Box(
        modifier = Modifier
            .testTag("color_table")
            .width(tableW)
            .height(tableHeight)
            .clip(corner)
            .border(ThemeTokens.editorTableLineDp, lineColor, corner),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            for (r in 0 until ThemeTokens.editorColorSlots) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(cell),
                ) {
                    for (c in 0 until ThemeTokens.editorColorColumns) {
                        val color =
                            TileColor.entries[c * ThemeTokens.editorColorSlots + r]
                        ColorCell(
                            color = color,
                            cellSide = cell,
                            selected = selected == color,
                            onColorChange = onColorChange,
                        )
                    }
                }
            }
        }
        TableGridLines(
            rows = ThemeTokens.editorColorSlots,
            cols = ThemeTokens.editorColorColumns,
        )
    }
}

@Composable
private fun RowScope.ColorCell(
    color: TileColor,
    cellSide: Dp,
    selected: Boolean,
    onColorChange: (TileColor) -> Unit,
) {
    val palette = LocalPalette.current
    val description = stringResource(colorDescriptionRes(color))
    Box(
        modifier = Modifier
            .weight(1f)
            .fillMaxHeight()
            .testTag("btn_color_${color.key}")
            .semantics { contentDescription = description }
            .background(palette.frameColor(color))
            .clickable { onColorChange(color) },
        contentAlignment = Alignment.Center,
    ) {
        if (selected) {
            Icon(
                imageVector = Icons.Filled.Check,
                contentDescription = null,
                tint = ThemeTokens.editorCheckTint(palette.frameColor(color)),
                modifier = Modifier.size(
                    ThemeTokens.editorColorCheckIconDp.coerceAtMost(
                        cellSide * ThemeTokens.editorColorCheckIconScale,
                    ),
                ),
            )
        }
    }
}

/**
 * DS3 §3.2/§3.3: the shared 1 dp grid lines of a table — verticals between
 * the columns and horizontals between the rows, drawn over the cells (the
 * outer border already frames the table). The canvas swallows no pointer
 * events, so the cells underneath stay clickable.
 */
@Composable
private fun BoxScope.TableGridLines(rows: Int, cols: Int) {
    val lineColor = MaterialTheme.colorScheme.outline
    Canvas(modifier = Modifier.fillMaxSize()) {
        val lineW = ThemeTokens.editorTableLineDp.toPx()
        for (c in 1 until cols) {
            val x = c * size.width / cols
            drawLine(
                color = lineColor,
                start = Offset(x, 0f),
                end = Offset(x, size.height),
                strokeWidth = lineW,
            )
        }
        for (r in 1 until rows) {
            val y = r * size.height / rows
            drawLine(
                color = lineColor,
                start = Offset(0f, y),
                end = Offset(size.width, y),
                strokeWidth = lineW,
            )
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
 * DS3 §3.2: the position scheme — ONE rectangle divided by shared 1 dp
 * outline lines into L × S cells: no gaps, no per-cell rounding (the outer
 * contour is rounded [ThemeTokens.editorTableCornerDp]). The cell proportion
 * equals the main screen's tile proportion and the table height equals the
 * row height, so the cell width follows from the two. The number is centred
 * in its cell; the current position is tinted with
 * [ThemeTokens.editorSchemeCurrentAlpha] of onSurface (darkening on the light
 * theme, lightening on the dark one). A tap moves the tile there (the
 * activity applies
 * [io.github.alexolvin.partypad.domain.PositionMover]).
 */
@Composable
private fun SchemeTable(
    gridSpec: GridSpec,
    position: Int,
    tableHeight: Dp,
    cellAspect: Float,
    onMoveTo: (Int) -> Unit,
) {
    val rows = gridSpec.L
    val cols = gridSpec.S
    val cellH = tableHeight / rows
    val tableW = cellH * cellAspect * cols
    val lineColor = MaterialTheme.colorScheme.outline
    val corner = RoundedCornerShape(ThemeTokens.editorTableCornerDp)
    Box(
        modifier = Modifier
            .testTag("scheme_table")
            .width(tableW)
            .height(tableHeight)
            .clip(corner)
            .border(ThemeTokens.editorTableLineDp, lineColor, corner),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            for (row in 0 until rows) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(cellH),
                ) {
                    for (col in 0 until cols) {
                        val index = gridSpec.tileIndexAt(row, col)
                        SchemeCell(
                            position1 = index + 1,
                            current = index + 1 == position,
                            onClick = { onMoveTo(index + 1) },
                        )
                    }
                }
            }
        }
        TableGridLines(rows = rows, cols = cols)
    }
}

/**
 * DS3 §3.2: one scheme cell — the number centred; the current position is
 * tinted with [ThemeTokens.editorSchemeCurrentAlpha] of onSurface.
 */
@Composable
private fun RowScope.SchemeCell(
    position1: Int,
    current: Boolean,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .weight(1f)
            .fillMaxHeight()
            .testTag("poscell_$position1")
            .background(
                if (current) {
                    MaterialTheme.colorScheme.onSurface.copy(
                        alpha = ThemeTokens.editorSchemeCurrentAlpha,
                    )
                } else {
                    Color.Transparent
                },
            )
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = position1.toString(),
            color = MaterialTheme.colorScheme.onSurface,
            fontSize = ThemeTokens.editorSchemeNumberSp,
        )
    }
}

/** DS1 §2.4: the hairline between editor sections (outlineVariant). */
@Composable
private fun SectionDivider() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(ThemeTokens.editorDividerHeightDp)
            .background(MaterialTheme.colorScheme.outlineVariant),
    )
}

/** DS2 §3.5: the track field — 44 dp high, 16 sp text, the duration inside at
 *  its right, and the 44 dp accent-filled «Выбрать» button. No section header
 *  (§3.4). */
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
        Row(
            modifier = Modifier
                .weight(1f)
                .height(ThemeTokens.editorTrackFieldHeightDp)
                .testTag("track_field")
                .clip(RoundedCornerShape(ThemeTokens.editorFieldCornerDp))
                .background(palette.fieldFill)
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
                .background(palette.accent)
                .clickable(onClick = onPickAudio)
                .padding(horizontal = ThemeTokens.editorSectionGapDp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = stringResource(R.string.editor_browse),
                color = palette.accentOn,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

/**
 * DS2 §3.7: the boundary buttons — the left pair (start) on the left half of
 * the row, the right pair (end) on the right half; every button is 48 dp high
 * and (half width − 8 dp gap) / 2 wide, the time label centred under its pair.
 */
@Composable
private fun BoundaryRow(
    startMs: Long,
    endMs: Long,
    onWaveformAction: (WaveformAction) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("editor_boundary_row"),
        horizontalArrangement = Arrangement.spacedBy(ThemeTokens.editorNudgePairGapDp),
    ) {
        BoundaryPair(
            modifier = Modifier.weight(1f),
            tagPrefix = "btn_nudge_start",
            groupTag = "waveform_group_start",
            label = stringResource(R.string.editor_waveform_group_start),
            timeText = TimeCode(startMs).format(),
            timeTag = "waveform_start_time",
            minusDescription = stringResource(R.string.editor_waveform_start_minus),
            plusDescription = stringResource(R.string.editor_waveform_start_plus),
            handle = WaveformHandle.START,
            onWaveformAction = onWaveformAction,
        )
        BoundaryPair(
            modifier = Modifier.weight(1f),
            tagPrefix = "btn_nudge_end",
            groupTag = "waveform_group_end",
            label = stringResource(R.string.editor_waveform_group_end),
            timeText = TimeCode(endMs).format(),
            timeTag = "waveform_end_time",
            minusDescription = stringResource(R.string.editor_waveform_end_minus),
            plusDescription = stringResource(R.string.editor_waveform_end_plus),
            handle = WaveformHandle.END,
            onWaveformAction = onWaveformAction,
        )
    }
}

@Composable
private fun BoundaryPair(
    modifier: Modifier,
    tagPrefix: String,
    groupTag: String,
    label: String,
    timeText: String,
    timeTag: String,
    minusDescription: String,
    plusDescription: String,
    handle: WaveformHandle,
    onWaveformAction: (WaveformAction) -> Unit,
) {
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .testTag(groupTag),
            horizontalArrangement = Arrangement.spacedBy(ThemeTokens.editorNudgePairGapDp),
        ) {
            BoundaryButton(
                tag = "${tagPrefix}_minus",
                icon = Icons.Filled.KeyboardArrowLeft,
                description = minusDescription,
                modifier = Modifier.weight(1f),
                onClick = { onWaveformAction(WaveformAction.Nudge(handle, -1)) },
            )
            BoundaryButton(
                tag = "${tagPrefix}_plus",
                icon = Icons.Filled.KeyboardArrowRight,
                description = plusDescription,
                modifier = Modifier.weight(1f),
                onClick = { onWaveformAction(WaveformAction.Nudge(handle, 1)) },
            )
        }
        Spacer(modifier = Modifier.height(ThemeTokens.editorNudgePairGapDp))
        Text(
            text = "$label $timeText",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall,
            maxLines = 1,
            modifier = Modifier.testTag(timeTag),
        )
    }
}

@Composable
private fun BoundaryButton(
    tag: String,
    icon: ImageVector,
    description: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val palette = LocalPalette.current
    val shape = RoundedCornerShape(ThemeTokens.editorFieldCornerDp)
    Box(
        modifier = modifier
            .testTag(tag)
            .height(ThemeTokens.editorNudgeButtonHeightDp)
            .clip(shape)
            .border(ThemeTokens.editorOutlineStrokeDp, MaterialTheme.colorScheme.outlineVariant, shape)
            .clickable(onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = palette.onSurface,
            modifier = Modifier.size(ThemeTokens.editorIconButtonGlyphDp),
        )
    }
}

/**
 * DS2 §3.8: the playback row — five equal-width 56 dp icon buttons in one row:
 * «С начала» (▏▶), «С указателя» (play_arrow), «Последние 4 с» (▶▕), «Стоп» and
 * «Сбросить» (restart_alt). Each carries a contentDescription and a long-press
 * tooltip with the same text; the button that started the running preview is
 * filled with the accent.
 */
@Composable
private fun PlaybackRow(
    playing: Boolean,
    playingSource: PreviewSource?,
    onWaveformAction: (WaveformAction) -> Unit,
) {
    // Row weight only counts on the Row's direct children; the buttons carry
    // their width through PlaybackIconButton's modifier parameter, so weight
    // never applied and the row collapsed to wrap-content width (DS2 §3.8).
    // BoxWithConstraints derives the equal cell width explicitly instead.
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("editor_playback_row"),
    ) {
        val cellDp = (maxWidth - ThemeTokens.editorPlaybackGapDp * ThemeTokens.editorPlaybackGapCount) /
            ThemeTokens.editorPlaybackButtonCount
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(ThemeTokens.editorPlaybackGapDp),
        ) {
            PlaybackIconButton(
                tag = "btn_play_from_start",
                iconVector = null,
                iconRes = R.drawable.ic_editor_play_from_start,
                description = stringResource(R.string.editor_pb_from_start),
                active = playing && playingSource == PreviewSource.FROM_START,
                modifier = Modifier.width(cellDp),
                onClick = { onWaveformAction(WaveformAction.PlayFromStart) },
            )
            PlaybackIconButton(
                tag = "btn_play_from_pointer",
                iconVector = Icons.Filled.PlayArrow,
                iconRes = 0,
                description = stringResource(R.string.editor_pb_from_pointer),
                active = playing && playingSource == PreviewSource.FROM_POINTER,
                modifier = Modifier.width(cellDp),
                onClick = { onWaveformAction(WaveformAction.PlayFromPointer) },
            )
            PlaybackIconButton(
                tag = "btn_play_last4s",
                iconVector = null,
                iconRes = R.drawable.ic_editor_play_last4s,
                description = stringResource(R.string.editor_pb_last4s),
                active = playing && playingSource == PreviewSource.LAST4,
                modifier = Modifier.width(cellDp),
                onClick = { onWaveformAction(WaveformAction.PlayLast4s) },
            )
            PlaybackIconButton(
                tag = "btn_play_stop",
                iconVector = Icons.Filled.Stop,
                iconRes = 0,
                description = stringResource(R.string.editor_pb_stop),
                active = false,
                modifier = Modifier.width(cellDp),
                onClick = { onWaveformAction(WaveformAction.StopPreview) },
            )
            PlaybackIconButton(
                tag = "btn_reset_clip",
                iconVector = Icons.Filled.RestartAlt,
                iconRes = 0,
                description = stringResource(R.string.editor_pb_reset),
                active = false,
                modifier = Modifier.width(cellDp),
                onClick = { onWaveformAction(WaveformAction.ResetClip) },
            )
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
    val shape = RoundedCornerShape(ThemeTokens.editorFieldCornerDp)
    val tint = if (active) palette.accentOn else palette.onSurface
    // The caller passes an explicit cell width (DS2 §3.8). Row weight is a
    // RowScope modifier and only counts on the Row's direct children, so the
    // width is applied here, on the Box that carries the touch target.
    TooltipBox(
        positionProvider = TooltipDefaults.rememberPlainTooltipPositionProvider(),
        state = rememberTooltipState(),
        tooltip = { PlainTooltip { Text(description) } },
    ) {
        Box(
            modifier = modifier
                .testTag(tag)
                .height(ThemeTokens.editorPlaybackButtonDp)
                .clip(shape)
                .background(if (active) palette.accent else Color.Transparent, shape)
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
 * −6…+6 dB, «Затухание» 0–5 s; each is slightly under a third of the row width
 * (8 dp gaps). The label sits above the track; every change is persisted by
 * the activity on release (instant-save, §3.1.2 — no Save button).
 */
@Composable
private fun ParamSliderColumns(
    draft: EditorDraft,
    onFadeInChange: (Int) -> Unit,
    onFadeOutChange: (Int) -> Unit,
    onGainChange: (Int) -> Unit,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(ThemeTokens.editorTightGapDp)) {
        ParamRegulator(
            label = stringResource(R.string.editor_fade_in),
            valueText = stringResource(
                R.string.editor_fade_value,
                draft.fadeInMs / Tunables.msPerSecond.toFloat(),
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
            valueText = if (draft.gainDbX10 == Tunables.gainDefaultDbX10) {
                stringResource(R.string.editor_gain_value_zero)
            } else {
                stringResource(
                    R.string.editor_gain_value,
                    draft.gainDbX10 / Tunables.gainDbX10PerDb.toFloat(),
                )
            },
            value = draft.gainDbX10.toFloat(),
            valueRange = Tunables.gainMinDbX10.toFloat()..Tunables.gainMaxDbX10.toFloat(),
            steps =
                (Tunables.gainMaxDbX10 - Tunables.gainMinDbX10) / Tunables.gainStepDbX10 - 1,
            testTag = "slider_gain",
            modifier = Modifier.weight(1f),
            onValueChange = { onGainChange(it.toInt()) },
        )
        ParamRegulator(
            label = stringResource(R.string.editor_fade_out),
            valueText = stringResource(
                R.string.editor_fade_value,
                draft.fadeOutMs / Tunables.msPerSecond.toFloat(),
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
 * DS3 §3.6: one regulator — the label above, a
 * [ThemeTokens.editorRegulatorTrackHeightDp] high track with
 * [ThemeTokens.editorRegulatorTrackCornerDp] rounded ends (the inactive part
 * at [ThemeTokens.editorRegulatorInactiveAlpha] of the accent, the active
 * part in the accent) and a 56×36 dp thumb pill on top of the track carrying
 * the current value centred (14 sp, contrast ≥ 4.5:1). The whole track height
 * is the touch zone: a press or drag anywhere maps the finger x to the value,
 * snapped to the step grid.
 */
@Composable
private fun ParamRegulator(
    label: String,
    valueText: String,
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
            val thumbW = ThemeTokens.editorRegulatorThumbWidthDp
            val thumbH = ThemeTokens.editorRegulatorThumbHeightDp
            val span = valueRange.endInclusive - valueRange.start
            val frac = ((value - valueRange.start) / span).coerceIn(0f, 1f)
            val travel = trackW - thumbW
            val thumbX = thumbW / Tunables.halfDivisor + travel * frac
            // The gesture lives on the Canvas: the thumb pill carries no pointer
            // input, so a touch anywhere on the track reaches it. BoxWithConstraintsScope's
            // maxWidth is captured here — PointerInputScope cannot see it.
            Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(valueRange, steps, testTag, trackW) {
                        val trackWpx = with(density) { trackW.toPx() }
                        val thumbWpx = with(density) {
                            ThemeTokens.editorRegulatorThumbWidthDp.toPx()
                        }
                        /** Finger at [xPx] → the value under it, snapped to a step. */
                        fun mapXToValue(xPx: Float): Float {
                            val travel = trackWpx - thumbWpx
                            if (travel <= 0f) return valueRange.start
                            val cx = xPx.coerceIn(
                                thumbWpx / Tunables.halfDivisor,
                                trackWpx - thumbWpx / Tunables.halfDivisor,
                            )
                            val frac = (cx - thumbWpx / Tunables.halfDivisor) / travel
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
                drawRoundRect(
                    color = palette.accent.copy(
                        alpha = ThemeTokens.editorRegulatorInactiveAlpha,
                    ),
                    cornerRadius = CornerRadius(r, r),
                )
                val activeW = (thumbW.toPx() / Tunables.halfDivisor +
                    travel.toPx() * frac).coerceIn(0f, size.width)
                val ar = r.coerceAtMost(activeW / Tunables.halfDivisor)
                drawRoundRect(
                    color = palette.accent,
                    size = Size(activeW, size.height),
                    cornerRadius = CornerRadius(ar, ar),
                )
            }
            // The thumb pill: the value text carries ≥ 4.5:1 against it
            // (onSurface on surface).
            Box(
                modifier = Modifier
                    .offset(
                        x = thumbX - thumbW / Tunables.halfDivisor,
                        y = (ThemeTokens.editorRegulatorTrackHeightDp - thumbH) /
                            Tunables.halfDivisor,
                    )
                    .width(thumbW)
                    .height(thumbH)
                    .clip(RoundedCornerShape(ThemeTokens.editorRegulatorThumbCornerDp))
                    .background(MaterialTheme.colorScheme.surface)
                    .border(
                        ThemeTokens.editorTableLineDp,
                        MaterialTheme.colorScheme.outlineVariant,
                        RoundedCornerShape(ThemeTokens.editorRegulatorThumbCornerDp),
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = valueText,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontSize = ThemeTokens.editorRegulatorValueSp,
                    maxLines = 1,
                )
            }
        }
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