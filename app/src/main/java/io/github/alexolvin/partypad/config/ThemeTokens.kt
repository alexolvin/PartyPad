package io.github.alexolvin.partypad.config

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.alexolvin.partypad.domain.TileColor
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * Single source of geometry and colour tokens (4.6). Gate G1 forbids literals in
 * `ui/`; all sizes and the tile frame colours are read from here. Types (Dp/Sp)
 * are inferred from the `dp`/`sp` extensions.
 */
object ThemeTokens {

    // --- TileColor frame colours (DS1 §2.3) ---------------------------------
    // Four palette keys per theme (owner decision 2026-12-09): blue, pink,
    // orange, grey — the UX4 §2.1 palette values of those four; each keeps
    // >= 3:1 (WCAG 1.4.11 non-text UI) against its own theme background.

    // --- Theme palettes (U1) -----------------------------------------------
    // One palette per theme; ui/theme/Theme wires them into Material3 and
    // exposes them via LocalPalette. No literal lives in ui/ (G1). All text
    // pairs >= 4.5:1 and icons/frames >= 3:1 (WCAG 2.1, verified by U1-1).
    data class ThemePalette(
        val background: Color,
        val surface: Color,
        val onSurface: Color,
        val onSurfaceVariant: Color,
        val primary: Color,
        val onPrimary: Color,
        val error: Color,
        val placeholderIcon: Color,
        val placeholderText: Color,
        /** TileColor frame colours of this theme (DS2 §3.3: eight keys). */
        val frameBlue: Color,
        val framePink: Color,
        val frameOrange: Color,
        val frameGrey: Color,
        val frameViolet: Color,
        val frameTeal: Color,
        val frameGreen: Color,
        val frameRed: Color,
        /**
         * DS1 §2.9 accent colour (light #6A3DE8, dark #9D7BFF): outline and
         * text of the playback buttons, the Browse fill, the sliders and the
         * waveform. [accentOn] is the ink over an accent fill (the Browse
         * label): white on the light accent, the dark screen ink on the light
         * dark-theme accent — both >= 4.5:1 (§2.9, table in the report).
         */
        val accent: Color,
        val accentOn: Color,
        /**
         * DS1 §1.3 / §2.10 screen background: the light theme is flat
         * #F7F7F9 (top == bottom), the dark theme a vertical gradient
         * #1A1633 → #0E0C1F; the settings screen uses the same pair (§2.10).
         */
        val screenBgTop: Color,
        val screenBgBottom: Color,
        /** DS1 §2.5 / §2.10: the track-name field fill (charcoal, #2A2547 dark). */
        val fieldFill: Color,
        /** DS4 §3: settings card fill (surfaceContainer) and 1 dp card border
         *  (outlineVariant) of the sample's visual language. */
        val surfaceContainer: Color,
        val outlineVariant: Color,
    /** Track-field text (DS3 §3.4: the light theme gets a light field
     *  with dark text, contrast ≥ 4.5:1). */
    val fieldText: Color,
        /** DS1 §1.6: the fill of the round pause button over a playing tile. */
        val playingButtonFill: Color,
        /**
         * AboutLibraries license badge chip (U1-2). The library default derives
         * the chip from a per-license hue; on dark that yields #1D5973 on
         * #1C242B (2.04:1, below the 4.5 text threshold). Both palettes below
         * override the chip with the M3 primary/onPrimary pair (dark 7.7:1,
         * light 6.4:1) so the chip text always clears WCAG 2.1.
         */
        val licenseBadgeContainer: Color = Color.Unspecified,
        val licenseBadgeContent: Color = Color.Unspecified,
    ) {
        /** The frame colour of a tile / mini tile for [color] in this palette. */
        fun frameColor(color: TileColor): Color = when (color) {
            TileColor.BLUE -> frameBlue
            TileColor.PINK -> framePink
            TileColor.ORANGE -> frameOrange
            TileColor.GREY -> frameGrey
            TileColor.VIOLET -> frameViolet
            TileColor.TEAL -> frameTeal
            TileColor.GREEN -> frameGreen
            TileColor.RED -> frameRed
        }
    }

    val darkPalette = ThemePalette(
        // UX4 §1.3: the dark background carries the drawn tile shadow — at
        // #121212 (L* 7.1) no darker band can reach the 8 L* acceptance gap,
        // so the background sits at the M3 dark surface level (#1C1B1F, L* 10.6).
        background = Color(0xFF1C1B1F),
        surface = Color(0xFF1C1B1F),
        onSurface = Color(0xFFE6E1E5),
        onSurfaceVariant = Color(0xFFCAC4D0),
        primary = Color(0xFFD0BCFF),
        onPrimary = Color(0xFF381E72),
        error = Color(0xFFF2B8B5),
        placeholderIcon = Color(0xFF9E9E9E),
        placeholderText = Color(0xFFBDBDBD),
        frameBlue = Color(0xFF4FC3F7),
        framePink = Color(0xFFF48FB1),
        frameOrange = Color(0xFFFFB74D),
        frameGrey = Color(0xFF9E9E9E),
        frameViolet = Color(0xFFB39DDB),
        frameTeal = Color(0xFF4DB6AC),
        frameGreen = Color(0xFF81C784),
        frameRed = Color(0xFFEF9A9A),
        accent = Color(0xFF9D7BFF),
        accentOn = Color(0xFF1A1633),
        screenBgTop = Color(0xFF1A1633),
        screenBgBottom = Color(0xFF0E0C1F),
        fieldFill = Color(0xFF2A2547),
        surfaceContainer = Color(0xFF241F3B),
        outlineVariant = Color(0xFF3E3A55),
        fieldText = Color.White,
        playingButtonFill = Color(0xFF45424E),
    ).let { it.copy(licenseBadgeContainer = it.onPrimary, licenseBadgeContent = it.primary) }

    val lightPalette = ThemePalette(
        background = Color(0xFFFFFBFE),
        surface = Color(0xFFFFFBFE),
        onSurface = Color(0xFF1C1B1F),
        onSurfaceVariant = Color(0xFF49454F),
        primary = Color(0xFF6750A4),
        onPrimary = Color(0xFFFFFFFF),
        error = Color(0xFFB3261E),
        placeholderIcon = Color(0xFF616161),
        placeholderText = Color(0xFF5F5F5F),
        frameBlue = Color(0xFF0288D1),
        framePink = Color(0xFFE91E7A),
        frameOrange = Color(0xFFEF6C00),
        frameGrey = Color(0xFF757575),
        frameViolet = Color(0xFF7E57C2),
        frameTeal = Color(0xFF00897B),
        frameGreen = Color(0xFF2E7D32),
        frameRed = Color(0xFFE53935),
        accent = Color(0xFF6A3DE8),
        accentOn = Color(0xFFFFFFFF),
        screenBgTop = Color(0xFFF7F7F9),
        screenBgBottom = Color(0xFFF7F7F9),
        // DS3 §3.4: the light-theme field is light (#ECE6F0) with dark
        // text (#1D1B20), contrast ≥ 4.5:1.
        fieldFill = Color(0xFFECE6F0),
        surfaceContainer = Color(0xFFEFEEF3),
        outlineVariant = Color(0xFFCAC4D0),
        fieldText = Color(0xFF1D1B20),
        playingButtonFill = Color.Black.copy(alpha = 0.45f),
    ).let { it.copy(licenseBadgeContainer = it.primary, licenseBadgeContent = it.onPrimary) }

    // --- Tile frame / shape (DS1 §1.5) --------------------------------------
    // Owner mockup 2026-12-09: a flat 2 dp colour frame, 16 dp corners; the
    // UX4 gradient ring / bevel treatment is gone with the thick grey frame.
    val tileBorderDp = 2.dp
    val tileCornerRadiusDp = 16.dp

    /** [color] with its HSL lightness shifted by [shift] (−1..1); the bevel
     *  (±[tileBevelLightShift]) and the ring gradient (±[tileFillGradientShift])
     *  are both built from it (UX4 §1.3). */
    fun lighten(color: Color, shift: Float): Color = shiftLightness(color, shift)
    /**
     * DS1 §1.5: the photo fills the whole tile — no inner frame and no white
     * margins — so the content box is the tile itself (inset 0); the caption
     * and the music-off icon draw over the photo, inside the 2 dp frame.
     */
    val tileContentInsetDp = 0.dp

    // --- Grid spacing (DS1 §1.4) --------------------------------------------
    val gridGapDp = 12.dp
    /** Edge margins of the grid (DS1 §1.4: «поля по краям 16 dp»). */
    val gridMarginDp = 16.dp

    // --- Tile name: auto-fit between min and max (3.1) ---------------------
    // DS1 §1.5: the caption chrome reserves 56dp (two 12dp insets + the 24dp
    // circle + the 8dp gap) from the name box, and at 90/270 the box width is
    // the tile height, so the 20-grapheme M stress name of T-P2-3 / NameFitTest
    // only fits far below the old 8sp floor. The floor is a last resort — the
    // auto-fit picks the largest size that fits, and normal names stay large.
    // 3sp (not 4sp): on the owner's S20+ the 90/270 box is ~67dp and 20 M's at
    // Medium 4sp measure ~72dp — the floor itself overflowed (NameFitDbg,
    // 2026-12-10); 3sp leaves ~15% margin at the same metrics.
    val nameFontMinSp = 3.sp
    val nameFontMaxSp = 18.sp

    // --- Position number badge (3.1) ---------------------------------------
    val positionBadgeFontSp = 10.sp
    val positionBadgePadDp = 4.dp

    // --- Name scrim over the photo bottom (DS1 §1.5) ------------------------
    // Transparent → black 60% over the bottom 40% of the tile height.
    /** Fraction of the tile height the scrim covers (DS1 §1.5). */
    val nameScrimFraction = 0.4f
    val nameGradientAlpha: Float = 0.6f

    // --- DS1 tile caption / playing overlay (§1.5, §1.6) --------------------
    /** Caption inset from the tile edges (DS1 §1.5: «отступы 12 dp»). */
    val captionInsetDp = 12.dp
    /** Colour circle beside the name in the caption (DS1 §1.5: 24 dp). */
    val captionCircleDp = 24.dp
    /** Gap between the caption circle and the name text. */
    val captionGapDp = 8.dp
    /** Muted music-off icon size on a track-less tile (DS1 §1.5: 18 dp). */
    val noTrackIconDp = 18.dp
    /** Outer glow of the playing tile (DS2 §2.4): blur radius 24 dp. */
    val playingGlowBlurDp = 24.dp
    /** Glow ink opacity at the tile edge (DS2 §2.4: 70%), dying to 0 outward. */
    val playingGlowEdgeAlpha = 0.7f
    /** Number of concentric strokes the glow fade is stepped into (DS2 §2.4):
     *  the strokes tile the annuli outside the tile edge and reproduce the
     *  70%→0 profile without relying on RenderEffect blur, which is a no-op
     *  on some devices. The count keeps each step below the perceptual
     *  threshold of an opacity jump on the light background. */
    val playingGlowRings = 48
    /** Round pause button over the playing tile (DS1 §1.6: 40 dp). */
    val playingButtonDp = 40.dp
    /** Pause-button inset from the tile's bottom-right corner. */
    val playingButtonInsetDp = 12.dp
    /** Pause glyph bar width inside the button. */
    val pauseBarWidthDp = 4.dp
    /** Gap between the two pause bars. */
    val pauseBarGapDp = 4.dp
    /** Pause glyph bar height as a fraction of the button size. */
    val pauseBarHeightFraction = 0.45f
    /** Pause glyph bar corner radius. */
    val pauseBarCornerRadiusDp = 2.dp

    // --- music_off glyph geometry (DS1 §1.5; fractions of the icon box) -----
    // The glyph is drawn by hand (no icons-extended dependency): a note head,
    // a stem and a slash, all positioned by these fractions (G1 keeps numbers
    // out of ui/).
    val noTrackHeadCx = 0.34f
    val noTrackHeadCy = 0.70f
    val noTrackHeadR = 0.20f
    val noTrackStemW = 0.12f
    val noTrackStemTop = 0.16f
    val noTrackSlashInset = 0.12f
    val noTrackStrokeFraction = 0.10f
    /** Lightness shift of the tile colour for the no-photo gradient top (DS1 §1.5). */
    val placeholderTopLightShift = 0.18f

    // --- DS1 screens / editor typography (§1.1, §2.1, §2) -------------------
    /** «Party Pad» title size in the grid top bar (DS2 §2.1: ~21 sp). */
    val topBarTitleSp = 21.sp
    /** Height of the grid top-bar row: title + «≡» on one row (DS2 §2.1). */
    val topBarRowDp = 56.dp
    /** «≡» menu glyph size in the grid top bar (DS1 §1.1). */
    val topBarMenuIconDp = 28.dp
    /** «Tile settings» title size (DS2 §3.1: ~23 sp, regular weight). */
    val editorTitleSp = 23.sp
    /** Editor preview width fraction of the top row (DS1 §2.2: ~58%). */
    val editorPreviewWidthFraction = 0.58f
    /** Cap of the editor colour swatch circle; the drawn size is fitted to the
     *  column height so four equal circles fit the preview face (DS1 §2.2/§3.7). */
    val editorColorCircleDp = 48.dp
    /** Colour slots per column of the editor palette (DS2 §3.3: 8 = 2×4). */
    val editorColorSlots = 4
    /** Columns of the editor palette, right of the preview (DS2 §3.3). */
    val editorColorColumns = 2
    /** Gap between the two palette columns (DS2 §3.3). */
    val editorColorColumnGapDp = 8.dp
    /** Check icon over the selected circle: fraction of the circle diameter. */
    val editorColorCheckIconScale = 0.6f
    /** Corner radius of the track field and the Browse button (DS1 §2.5). */
    val editorFieldCornerDp = 12.dp
    /** Height of the track-name field and the Browse button (DS2 §3.4: 44 dp). */
    val editorTrackFieldHeightDp = 44.dp
    /** Track-name text size inside the field (DS2 §3.4: 16 sp). */
    val editorFieldTextSp = 16.sp
    /** Hairline between editor sections (DS1 §2.4). */
    val editorDividerHeightDp = 1.dp
    /** Height of the boundary nudge buttons (DS2 §3.6: 48 dp); the width is
     *  the half-width pair term below. */
    val editorNudgeButtonHeightDp = 48.dp
    /** Gap inside a boundary pair and between the two pairs (DS2 §3.6: 8 dp). */
    val editorNudgePairGapDp = 8.dp
    /** Height of the five playback buttons in one row (DS2 §3.8: 56 dp). */
    val editorPlaybackButtonDp = 56.dp
    /** Equal gap between the five playback buttons (DS2 §3.8). */
    val editorPlaybackGapDp = 8.dp
    /** Playback-row button count, as a float for cell-width division (DS2 §3.8). */
    val editorPlaybackButtonCount = 5f
    /** Playback-row inter-button gap count: button count − 1 (DS2 §3.8). */
    val editorPlaybackGapCount = 4f
    /** Glyph size inside the playback buttons (DS2 §3.8). */
    val editorPlaybackIconDp = 28.dp
    /** Stroke of the outline playback buttons and nudge buttons (DS1 §2.6/§2.8). */
    val editorOutlineStrokeDp = 1.dp


    // --- Editor touch targets (UX2 §3.6.5) ----------------------------------
    /** Minimum touch size of every icon button (WCAG 2.5.5 / UX2 §3.6.5). */
    val iconButtonTouchDp = 48.dp
    /** Padding + glyph size of the pencil chip on the editor preview (§3.2.3). */
    val editorPencilPadDp = 4.dp
    val editorPencilIconSizeDp = 24.dp
    /** Glyph size of the generic editor icon buttons (§3.6.5). */
    val editorIconButtonGlyphDp = 24.dp
    /** Glyph of the check mark over the selected colour swatch (UX4 §2.1). */
    val editorColorCheckIconDp = 24.dp

    // --- Editor photo sheet (§3.3.1) ----------------------------------------
    /** Height of the two large sheet tiles («Камера» / «Галерея»). */
    val editorSheetTileHeightDp = 96.dp
    val editorSheetIconDp = 32.dp

    // --- Crop screen (WP4 §2.2) ----------------------------------------------
    /** Alpha of the dim ring outside the crop frame; the photo shows through. */
    val cropDimAlpha = 0.55f
    /** Ink of the dim ring (over the photo, so black reads as a shadow). */
    val cropDimColor: Color = Color.Black
    /** Stroke of the crop frame outline (§2.2: «рамка в пропорции плитки»). */
    val cropFrameStrokeDp = 2.dp

    // --- Editor position scheme (DS2 §3.2) -----------------------------------
    /** Thin outline of a scheme cell. */
    val editorMiniMapBorderDp = 1.dp
    /** Fill of the current scheme cell: onSurface at this alpha — a dark
     *  tint on the light theme, a light one on the dark (§3.2). */
    val editorSchemeCurrentAlpha = 0.25f
    /** Size of the position number centred in a scheme cell. */
    val editorSchemeNumberSp = 12.sp

    // --- Position number badge (3.1) ---------------------------------------
    val badgeBackground: Color = Color(0xCC000000)
    val badgeOnBackground: Color = Color(0xFFFFFFFF)

    // --- Placeholder silhouette (3.1) --------------------------------------
    // U1: tints come from the active ThemePalette (LocalPalette), not flat
    // literals — the old single-colour vals failed 4.5:1 on the light theme.
    val placeholderIconSizeDp = 44.dp

    // --- Settings button (D10) ---------------------------------------------
    val settingsButtonSizeDp = 40.dp
    val settingsButtonPaddingDp = 8.dp

    // --- DS4 §2: full-screen grid bottom gap --------------------------------
    // The old bottom panel is gone (owner 2026-12-11, DS4 §1–§2): the grid
    // runs to the screen bottom; the lower gap is max(nav inset, this value,
    // the rounded-corner margin computed from WindowInsets in GridScreen).
    val gridBottomMinDp = 8.dp

    /**
     * DS4 §2: the (bottom, side) grid gaps for the rounded-corner screen.
     * [radiusDp] is the screen corner radius from `WindowInsets.getRoundedCorner`
     * (0 when the API gives none); [navDp] the navigation-bar inset. The bottom
     * gap is max(nav, [gridBottomMinDp], corner margin); the side margin widens
     * the same way when the arc demands it at the bottom corners.
     */
    fun gridBottomGapsDp(radiusDp: Float, navDp: Float): Pair<Float, Float> {
        var side = gridMarginDp.value
        var bottom = maxOf(navDp, gridBottomMinDp.value)
        if (radiusDp <= 0f) return bottom to side
        bottom = maxOf(bottom, cornerMarginDp(radiusDp, side))
        side = maxOf(side, cornerMarginDp(radiusDp, bottom))
        if (side > gridMarginDp.value) {
            bottom = maxOf(bottom, cornerMarginDp(radiusDp, side))
        }
        return bottom to side
    }

    /**
     * The smallest gap along one axis keeping the corner point of a tile whose
     * other-axis gap is [otherDp] inside the screen's corner circle (centre
     * ([radiusDp], [radiusDp]) from the physical corner). A coordinate already
     * beyond the arc region ([otherDp] ≥ radius) imposes no gap.
     */
    private fun cornerMarginDp(radiusDp: Float, otherDp: Float): Float {
        if (otherDp >= radiusDp) return 0f
        val t = radiusDp * radiusDp - (radiusDp - otherDp) * (radiusDp - otherDp)
        return if (t <= 0f) radiusDp else radiusDp - sqrt(t).toFloat()
    }

    // --- Screens (settings stub, P2) ---------------------------------------
    val screenPaddingDp = 16.dp

    // --- Editor (3.3, P3) ---------------------------------------------------
    // Owner 2026-12-06: compact editor — a shorter preview and tighter section
    // gaps so the screen is not stretched vertically.
    val editorPhotoPreviewHeightDp = 112.dp
    val editorSectionGapDp = 10.dp
    val editorChipPadDp = 12.dp

    // --- Settings (DS3 §2.4) --------------------------------------------------
    // Background swatch grid: four per row, the picked one carries a check.
    val settingsBgSwatchColumns = 4
    val settingsBgSwatchDp = 36.dp
    val settingsBgCheckDp = 20.dp
    val settingsBgSwatchBorderDp = 1.dp
    val settingsBgBorderAlpha = 0.35f

    // --- Settings screen design (DS4 §3, sample .agent/design/settings.jpg) --
    val settingsTopBarRowDp = 56.dp
    val settingsTopBarTitleSp = 26.sp
    val settingsTopBarBackDp = 28.dp
    val settingsCardCornerDp = 16.dp
    val settingsCardBorderDp = 1.dp
    val settingsGroupGapDp = 24.dp
    val settingsGroupLabelGapDp = 8.dp
    val settingsGroupLabelSp = 12.sp
    val settingsRowHeightDp = 56.dp
    val settingsRowPadHdP = 16.dp
    val settingsRowIconDp = 24.dp
    val settingsRowIconGapDp = 16.dp
    val settingsChevronDp = 20.dp
    val settingsInfoCircleDp = 48.dp
    val settingsInfoIconDp = 28.dp
    val settingsInfoTitleSp = 18.sp
    val settingsDividerHeightDp = 1.dp
    /** DS4 §4: background picker — the image thumbnail is ~1/5 of a row wide,
     *  screen proportion, 8 dp corners. */
    val settingsBgThumbCornerDp = 8.dp
    val settingsBgThumbCount = 5
    /** DS4 §4: the thumbnail aspect is the owner pictures' screen proportion. */
    val settingsBgThumbAspect = 1440f / 3120f
    /** DS4 §3: the «Фон экрана» row carries a 24 dp miniature of the pick. */
    val settingsBgMiniDp = 24.dp
    val settingsBgMiniCornerDp = 4.dp
    /** DS4 §4.2: the selected background item gets an accent border + check. */
    val settingsBgSelectedBorderDp = 2.dp
    val settingsBgThumbCheckCircleDp = 20.dp
    val settingsBgThumbCheckIconDp = 14.dp
    /** DS4 §3: the info card sits a screen padding below the top-bar line. */
    val settingsInfoTopGapDp = 16.dp
    /** DS4 §3: the app-icon circle is the accent at this alpha. */
    val settingsInfoCircleAlpha = 0.22f
    /** DS4 §4.4: the title-row overlay over an image background peaks here. */
    val gridOverlayTopAlpha = 0.35f
    /** WP4 §4: the title row breathes below the status-bar inset (the scroll
     *  content already carries [systemBarsPadding]) so the status-bar-bottom →
     *  preview-top distance clears the 48 dp check with the title in between. */
    val editorTitleTopPadDp = 8.dp
    /** WP4 §4: title → preview distance is 16 dp; the parent Column already
     *  spaces children by [editorSectionGapDp], so the title carries the rest. */
    val editorTitleBottomPadDp = 6.dp

    // --- Per-tile param rows (UX3 §1.5) --------------------------------------
    /** Fixed label / value columns of the param slider rows, so the slider width
     *  stays stable while the value text changes (0.0 с → 2.0 с, 0 dB → +1.5 dB). */
    val editorParamLabelWidthDp = 88.dp
    val editorParamValueWidthDp = 64.dp

    // --- Waveform editor (U2) -------------------------------------------------
    /** Height of the waveform canvas in the editor (U2). */
    val waveformHeightDp = 96.dp
    /** Stroke of the envelope lines (U2). */
    val waveformEnvelopeStrokeDp = 1.dp
    /** Stroke of the clip-bound bracket markers (DS1 §2.6; DS3 §3.5:
     *  the visible line is 3× wider). */
    val waveformHandleWidthDp = 9.dp
    /** Horizontal half-length of the bracket serifs on top and bottom
     *  (DS1 §2.6; DS3 §3.5: scales with the 3× line width, same 2:1
     *  serif:line ratio). */
    val waveformBracketSerifDp = 18.dp
    /** Buttons in one «‹ ›» nudge pair (DS1 §2.6); each is [editorNudgeButtonDp]. */
    val editorNudgeButtonsPerGroup = 2
    /** Stroke of the playhead line (U2). */
    val waveformPlayheadWidthDp = 2.dp
    /**
     * Background-coloured halo drawn under the playhead line (UX2 §3 / U1-2): at
     * t = 0 the playhead sits on the Start handle, and a bare onSurface line over
     * the primary handle sampled as 1.35:1 dark; the halo makes the pixels behind
     * the line the real canvas background in both themes.
     */
    val waveformPlayheadHaloDp = 2.dp
    /**
     * Horizontal grab band around each boundary handle (U2; DS3 §3.5:
     *  48 dp wide). The touch target is centred on the line, so the offset
     *  to its edge is a half of this band (derived here — config/ is
     *  outside gate G1). When the two boundary markers sit closer than
     *  the band, the zones split at the midpoint between them.
     */
    val waveformHandleGrabDp = 48.dp
    val waveformHandleGrabHalfDp = waveformHandleGrabDp / 2

    /**
     * The playhead keeps its own narrower centred band (DS3 §3.5 changes
     * the boundary handles only; the playhead node centre must stay on
     * the playhead line for the U2 position read-back).
     */
    val waveformPlayheadGrabDp = 24.dp
    val waveformPlayheadGrabHalfDp = waveformPlayheadGrabDp / 2
    /**
     * Opacity of the dim overlay outside the selected [Start, End]: DS1 §2.6
     * keeps the outside of the segment at 35 % brightness, so the screen-
     * coloured cover hides 65 % of the accent bars underneath.
     */
    val waveformDimAlpha = 0.65f

    // --- Waveform window (WP4 §3a) -------------------------------------------
    /** Height of the overview strip above the wave: whole track, segment
     *  filled, visible window outlined (§3a.2). */
    val waveformOverviewHeightDp = 24.dp
    /** Fill alpha of the segment region inside the overview strip. */
    val waveformOverviewSegmentAlpha = 0.45f
    /** Stroke of the window outline in the overview strip (§3a.2). */
    val waveformOverviewWindowStrokeDp = 1.dp
    /** Gap between the overview strip and the wave canvas (§3a.2). */
    val waveformOverviewGapDp = 4.dp
    /** §3a.3: band at the window edge — a handle dragged inside it shifts the
     *  window (1 s per 100 ms) instead of only moving the boundary. */
    val waveformEdgeBandDp = 24.dp
    /**
     * Full-scale amplitude of PCM16 — normalises the envelope to the canvas
     * height (U2). [waveformHalfDivisor] centres it vertically.
     */
    const val waveformFullScale = 32767
    const val waveformHalfDivisor = 2

    // DS1 §1.6: the playing tile shows the colour glow + the pause button
    // instead of the 3.6 pulsing frame / progress arc; the arc angle is still
    // reported through [io.github.alexolvin.partypad.ui.main.TileSemantics].

    /**
     * HSL-lightness shift of [color] by [dL] (−1..1), used for the tile bevel
     * (UX4 §1.3: «светлая = цвет рамки +30% светлоты, тёмная = −30%»).
     */
    private fun shiftLightness(color: Color, dL: Float): Color {
        val r = color.red
        val g = color.green
        val b = color.blue
        val maxC = max(max(r, g), b)
        val minC = min(min(r, g), b)
        val l = (maxC + minC) / 2f
        val delta = maxC - minC
        val s = if (delta == 0f) 0f else delta / (1f - abs(2f * l - 1f))
        val h = when {
            delta == 0f -> 0f
            maxC == r -> ((g - b) / delta) % 6f
            maxC == g -> (b - r) / delta + 2f
            else -> (r - g) / delta + 4f
        }
        val hNorm = (if (h < 0f) h + 6f else h) / 6f
        return hslToRgb(hNorm, s, (l + dL).coerceIn(0f, 1f))
    }

    /** HSL (h in 0..1) → RGB; the inverse half of [shiftLightness]. */
    private fun hslToRgb(h: Float, s: Float, l: Float): Color {
        fun channel(n: Float): Float {
            val k = (n + h * 12f) % 12f
            val a = s * min(l, 1f - l)
            return l - a * max(-1f, min(k - 3f, min(9f - k, 1f)))
        }
        return Color(channel(0f), channel(8f), channel(4f))
    }

    // --- DS3 §3 editor layout -------------------------------------------------
    /** §3.1/§3.6: the tight gap — between the three top-row elements and the
     *  three regulators (8 dp). */
    val editorTightGapDp = 8.dp
    /** §3.1: the preview width reserves the tight gap on both sides. */
    val editorTightGapCount = 2
    /** §3.2/§3.3: the shared-border tables — rounding on the outer contour
     *  only. */
    val editorTableCornerDp = 4.dp
    /** §3.2/§3.3: the shared 1 dp grid lines inside the tables. */
    val editorTableLineDp = 1.dp
    /** §3.6: the regulator track — 40 dp high, rounded 20 dp ends. */
    val editorRegulatorTrackHeightDp = 40.dp
    val editorRegulatorTrackCornerDp = 20.dp
    /** §3.6: the thumb pill — 56×36 dp, carries the value text. */
    val editorRegulatorThumbWidthDp = 56.dp
    val editorRegulatorThumbHeightDp = 36.dp
    val editorRegulatorThumbCornerDp = 18.dp
    /** §3.6: the value text inside the thumb. */
    val editorRegulatorValueSp = 14.sp
    /** §3.6: the inactive track portion — the accent at this alpha. */
    val editorRegulatorInactiveAlpha = 0.25f
    /** §3.6: gap between the regulator label and its track. */
    val editorRegulatorLabelGapDp = 4.dp

    /**
     * DS3 §3.3: the colour-cell check tint — white on dark fills, dark on
     * light ones, chosen by luminance so the check keeps ≥ 3:1 contrast
     * against every DS2 palette colour in both themes (the crossover sits
     * where both sides already exceed 3:1).
     */
    fun editorCheckTint(fill: Color): Color {
        fun lin(v: Float): Float =
            if (v <= 0.04045f) v / 12.92f else ((v + 0.055f) / 1.055f).pow(2.4f)
        fun luminance(c: Color): Float =
            0.2126f * lin(c.red) + 0.7152f * lin(c.green) + 0.0722f * lin(c.blue)
        return if (luminance(fill) > 0.2f) Color(0xFF1D1B20) else Color.White
    }
}
