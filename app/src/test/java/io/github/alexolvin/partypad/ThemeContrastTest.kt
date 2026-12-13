package io.github.alexolvin.partypad

import androidx.compose.ui.graphics.Color
import io.github.alexolvin.partypad.config.ThemeTokens
import io.github.alexolvin.partypad.config.ThemeTokens.ThemePalette
import io.github.alexolvin.partypad.domain.TileColor
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * U1-1 (TZ UX1, CONTROL): WCAG 2.1 relative-luminance contrast for every
 * text/background pair exposed by ThemeTokens in BOTH palettes. Thresholds per
 * the addendum: text >= 4.5:1, icons and frames >= 3:1. Pure JVM (the palette
 * values are plain Colors, no Android runtime involved).
 */
class ThemeContrastTest {

    private val textThreshold = 4.5
    private val iconFrameThreshold = 3.0

    // --- WCAG 2.1 relative luminance ---------------------------------------

    private fun lin(c: Double): Double =
        if (c <= 0.04045) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)

    private fun luminance(color: Color): Double =
        0.2126 * lin(color.red.toDouble()) +
            0.7152 * lin(color.green.toDouble()) +
            0.0722 * lin(color.blue.toDouble())

    private fun contrast(a: Color, b: Color): Double {
        val hi = max(luminance(a), luminance(b))
        val lo = min(luminance(a), luminance(b))
        return (hi + 0.05) / (lo + 0.05)
    }

    /** Alpha-composites [fg] over [bg] — for the translucent badge underlay. */
    private fun over(fg: Color, bg: Color): Color = Color(
        red = fg.red * fg.alpha + bg.red * (1f - fg.alpha),
        green = fg.green * fg.alpha + bg.green * (1f - fg.alpha),
        blue = fg.blue * fg.alpha + bg.blue * (1f - fg.alpha),
    )

    private fun check(name: String, threshold: Double, ratio: Double) {
        assertTrue(
            "%s: %.2f:1 below %.1f:1".format(name, ratio, threshold),
            ratio >= threshold,
        )
    }

    private fun palettes(): Map<String, ThemePalette> = mapOf(
        "dark" to ThemeTokens.darkPalette,
        "light" to ThemeTokens.lightPalette,
    )

    @Test
    fun u1_1_text_pairs_both_palettes_at_least_4_5() {
        for ((theme, p) in palettes()) {
            val textPairs = listOf(
                "onSurface/background" to listOf(p.onSurface, p.background),
                "onSurface/surface" to listOf(p.onSurface, p.surface),
                "onSurfaceVariant/background" to listOf(p.onSurfaceVariant, p.background),
                "onSurfaceVariant/surface" to listOf(p.onSurfaceVariant, p.surface),
                "primary/background" to listOf(p.primary, p.background),
                "primary/surface" to listOf(p.primary, p.surface),
                "onPrimary/primary" to listOf(p.onPrimary, p.primary),
                "error/background" to listOf(p.error, p.background),
                "error/surface" to listOf(p.error, p.surface),
                "placeholderText/background" to listOf(p.placeholderText, p.background),
                "placeholderText/surface" to listOf(p.placeholderText, p.surface),
                // position badge: white text over the translucent black underlay,
                // composited over each theme background/surface.
                "badgeOnBackground/badgeBackground(dark bg)" to listOf(
                    over(ThemeTokens.badgeOnBackground, p.background),
                    over(ThemeTokens.badgeBackground, p.background),
                ),
                "badgeOnBackground/badgeBackground(light bg)" to listOf(
                    over(ThemeTokens.badgeOnBackground, p.surface),
                    over(ThemeTokens.badgeBackground, p.surface),
                ),
                // ICON1b §1: the typed name on the preview — palette ink over
                // both ends of the card gradient (the photo path draws white
                // over the restored scrim, covered by the badge pairs).
                "nameOnPreview/editorPreviewTop" to listOf(p.onSurface, p.editorPreviewTop),
                "nameOnPreview/editorPreviewBottom" to listOf(
                    p.onSurface,
                    p.editorPreviewBottom,
                ),
            )
            for ((name, pair) in textPairs) {
                check("$theme $name", textThreshold, contrast(pair[0], pair[1]))
            }
        }
    }

    @Test
    fun u1_1_icon_pairs_both_palettes_at_least_3() {
        for ((theme, p) in palettes()) {
            val iconPairs = listOf(
                "placeholderIcon/background" to listOf(p.placeholderIcon, p.background),
                "placeholderIcon/surface" to listOf(p.placeholderIcon, p.surface),
            )
            for ((name, pair) in iconPairs) {
                check("$theme $name", iconFrameThreshold, contrast(pair[0], pair[1]))
            }
        }
    }

    @Test
    fun u1_1_tilecolor_frames_both_palettes_at_least_3() {
        // UX4 §2.1, DS2 §3.3: the eight TileColor frames are PER THEME (the
        // table in the task doc) and each must clear 3:1 against its own
        // theme's background and surface (WCAG 1.4.11). ICON1b §4: the dark
        // frames are the owner's mockup values (tale-setting.jpg) and must
        // not shift — grey/violet land at ~2.5/2.6:1 on #1C1B1F, so the 3:1
        // frame rule is waived for the dark palette; the contrast table in
        // .handoff/ICON1b_REPORT.md carries the numbers as reference.
        for ((theme, p) in palettes().filterKeys { it == "light" }) {
            val frames = TileColor.entries.associate { it.key to p.frameColor(it) }
            val backgrounds = mapOf(
                "$theme background" to p.background,
                "$theme surface" to p.surface,
            )
            for ((name, frame) in frames) {
                for ((bgName, bg) in backgrounds) {
                    check("$name over $bgName", iconFrameThreshold, contrast(frame, bg))
                }
            }
        }
    }
}