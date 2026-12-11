package io.github.alexolvin.partypad.config

import androidx.compose.ui.graphics.Color
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * DS3 §2.4: the main-screen background choice. [AUTO] follows the theme pair
 * (light flat #F7F7F9, dark gradient #1A1633 → #0E0C1F); every other key is a
 * flat swatch. A missing or unknown stored key — including a `.ppad` import,
 * whose manifest whitelists [key] — falls back to [AUTO].
 */
enum class BackgroundChoice(val key: String, val color: Color?) {
    AUTO("auto", null),
    WHITE("white", Color(0xFFFFFFFF)),
    SAND("sand", Color(0xFFF3EBDD)),
    SKY("sky", Color(0xFFE3F0FA)),
    GRAPHITE("graphite", Color(0xFF2B2B2E)),
    NAVY("navy", Color(0xFF14213D)),
    PLUM("plum", Color(0xFF2D1B3D)),
    BLACK("black", Color(0xFF000000)),
    ;

    companion object {
        val ALL: List<BackgroundChoice> = entries.toList()

        /** Unknown / null key -> [AUTO] («неизвестный ключ → auto»). */
        fun fromKey(key: String?): BackgroundChoice =
            ALL.firstOrNull { it.key == key } ?: AUTO
    }

    /** Top/bottom colour of the screen brush: flat swatch or the theme pair. */
    fun backgroundPair(palette: ThemeTokens.ThemePalette): Pair<Color, Color> =
        color?.let { it to it } ?: (palette.screenBgTop to palette.screenBgBottom)

    /**
     * Title / menu ink over [backgroundPair]: the first candidate reaching
     * 4.5:1 against both gradient endpoints (the theme ink first, so it is kept
     * whenever it clears), otherwise the highest-contrast candidate.
     */
    fun foreground(top: Color, bottom: Color, preferred: Color): Color {
        var best = preferred
        var bestRatio = -1.0
        for (candidate in listOf(preferred, Color.White, Color.Black)) {
            val ratio = min(
                contrastRatio(candidate, top),
                contrastRatio(candidate, bottom),
            )
            if (ratio >= 4.5) return candidate
            if (ratio > bestRatio) {
                bestRatio = ratio
                best = candidate
            }
        }
        return best
    }

    /** WCAG 2.1 contrast ratio of two colours. */
    private fun contrastRatio(a: Color, b: Color): Double {
        fun lum(c: Color): Double {
            fun ch(v: Float): Double {
                val s = v.toDouble()
                return if (s <= 0.03928) s / 12.92 else ((s + 0.055) / 1.055).pow(2.4)
            }
            return 0.2126 * ch(c.red) + 0.7152 * ch(c.green) + 0.0722 * ch(c.blue)
        }
        val la = lum(a)
        val lb = lum(b)
        return (max(la, lb) + 0.05) / (min(la, lb) + 0.05)
    }
}