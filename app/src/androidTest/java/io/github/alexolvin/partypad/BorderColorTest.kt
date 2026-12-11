package io.github.alexolvin.partypad

import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.alexolvin.partypad.config.ThemeMode
import io.github.alexolvin.partypad.config.ThemeTokens
import kotlinx.coroutines.flow.first
import io.github.alexolvin.partypad.domain.TileColor
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.cbrt
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * T-P2-4: the tile frame colour is the TileColor token (UX4 §2.1, replaces the
 * WP1 gender tokens). For blue/pink/violet tiles the pixel at the MIDDLE of the
 * border must equal the token colour within `criteria.yaml` `p2.delta_e_max`
 * (CIE76 ΔE).
 */
@RunWith(AndroidJUnit4::class)
class BorderColorTest {

    @get:Rule
    val rule: AndroidComposeTestRule<*, MainActivity> = createAndroidComposeRule<MainActivity>()

    @Test
    fun borderColourMatchesTileColorToken() {
        P2Setup.populate()
        P2Setup.setTile(0) { it.copy(color = TileColor.BLUE) }
        P2Setup.setTile(1) { it.copy(color = TileColor.PINK) }
        P2Setup.setTile(2) { it.copy(color = TileColor.ORANGE) }
        P2Setup.awaitGrid(rule)

        val density = ApplicationProvider.getApplicationContext<TestApp>()
            .resources.displayMetrics.density
        val borderPx = (ThemeTokens.tileBorderDp.value * density).roundToInt()

        // UX2 §4.3: the frame tokens are per theme — resolve the active palette
        // the same way the UI does (settings tag + system night mode).
        val app = ApplicationProvider.getApplicationContext<TestApp>()
        val tag = kotlinx.coroutines.runBlocking { app.container.settings.themeMode.first() }
        val systemDark = (app.resources.configuration.uiMode and
            android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES
        val palette = if (ThemeMode.fromTag(tag).resolve(systemDark)) {
            ThemeTokens.darkPalette
        } else {
            ThemeTokens.lightPalette
        }
        val cases = listOf(
            Triple(1, TileColor.BLUE, palette.frameColor(TileColor.BLUE)),
            Triple(2, TileColor.PINK, palette.frameColor(TileColor.PINK)),
            Triple(3, TileColor.ORANGE, palette.frameColor(TileColor.ORANGE)),
        )
        for ((position, color, token) in cases) {
            val bmp = rule.onNodeWithTag("tile_$position", useUnmergedTree = true)
                .captureToImage().asAndroidBitmap()
            // UX4 §1.3: the ring carries a vertical gradient (light top → token
            // middle → dark bottom), so the top-border pixel is the lightened
            // end, not the token. The MIDDLE of the left border sits at the
            // gradient's middle stop — exactly the token colour — on a straight,
            // non-corner segment (the 3 dp bevel is drawn inside the ring, over
            // the content, never over the stroke itself).
            val x = borderPx / 2
            val y = bmp.height / 2
            val pixel = bmp.getPixel(x, y)
            val dE = deltaE76(pixel, token.toArgb())
            assertTrue(
                "tile $position ($color) border ΔE=$dE must be ≤ ${DELTA_E_MAX} " +
                    "(sampled 0x${Integer.toHexString(pixel)}, token 0x${Integer.toHexString(token.toArgb())})",
                dE <= DELTA_E_MAX,
            )
        }
    }

    companion object {
        // criteria.yaml `p2.delta_e_max` (CIE76); kept in sync by review.
        private const val DELTA_E_MAX = 3.0
    }
}

// ---- sRGB -> CIE L*a*b* and CIE76 ΔE (test helper) ------------------------

private fun srgbToLinear(c: Double): Double {
    val v = c / 255.0
    return if (v <= 0.04045) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4)
}

private fun rgbToLab(rgb: Int): Triple<Double, Double, Double> {
    val r = srgbToLinear(((rgb shr 16) and 0xFF) / 255.0)
    val g = srgbToLinear(((rgb shr 8) and 0xFF) / 255.0)
    val b = srgbToLinear((rgb and 0xFF) / 255.0)
    val x = r * 0.4124564 + g * 0.3575761 + b * 0.1804375
    val y = r * 0.2126729 + g * 0.7151522 + b * 0.0721750
    val z = r * 0.0193339 + g * 0.1191920 + b * 0.9503041
    val xn = 0.95047
    val yn = 1.0
    val zn = 1.08883
    fun f(t: Double) = if (t > 0.008856) cbrt(t) else 7.787 * t + 16.0 / 116.0
    val fx = f(x / xn)
    val fy = f(y / yn)
    val fz = f(z / zn)
    return Triple(116.0 * fy - 16.0, 500.0 * (fx - fy), 200.0 * (fy - fz))
}

private fun deltaE76(rgb1: Int, rgb2: Int): Double {
    val (l1, a1, b1) = rgbToLab(rgb1)
    val (l2, a2, b2) = rgbToLab(rgb2)
    return sqrt((l1 - l2) * (l1 - l2) + (a1 - a2) * (a1 - a2) + (b1 - b2) * (b1 - b2))
}
