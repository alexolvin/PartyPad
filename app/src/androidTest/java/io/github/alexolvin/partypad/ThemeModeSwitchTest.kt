package io.github.alexolvin.partypad

import android.graphics.Bitmap
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.alexolvin.partypad.config.ThemeMode
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * U1-3 (TZ UX1, CONTROL): the resolved palette matches the theme mode in all
 * six combinations — (SYSTEM|LIGHT|DARK) x (night yes|no). Night mode is flipped
 * with `cmd uimode night yes/no` through the instrumentation UiAutomation (the
 * broker has no dev op for it; the TZ allows this path). A pixel on bare
 * palette background (the vertical gutter between the two tile columns at
 * row-1 height — the old top gear lane is gone since UX4 §1.2) must read as
 * the dark or light palette background accordingly.
 */
@RunWith(AndroidJUnit4::class)
class ThemeModeSwitchTest {

    @get:Rule
    val rule: AndroidComposeTestRule<*, MainActivity> = createAndroidComposeRule<MainActivity>()

    private val expected = listOf(
        Triple(ThemeMode.SYSTEM, true, true),
        Triple(ThemeMode.SYSTEM, false, false),
        Triple(ThemeMode.LIGHT, true, false),
        Triple(ThemeMode.LIGHT, false, false),
        Triple(ThemeMode.DARK, true, true),
        Triple(ThemeMode.DARK, false, true),
    )

    @Test
    fun paletteMatchesModeInAllSixCombinations() {
        P2Setup.populate()
        P2Setup.awaitGrid(rule)
        try {
            for ((mode, night, expectDark) in expected) {
                runBlocking { P2Setup.container().settings.setThemeMode(mode.tag) }
                shell("cmd uimode night " + if (night) "yes" else "no")
                // The uiMode change arrives as a handled configuration change
                // (configTick triggers recomposition); give the frame time to land.
                Thread.sleep(1200)
                rule.waitForIdle()
                val dark = isDarkBackground(
                    InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot(),
                )
                assertEquals("theme=$mode night=$night", expectDark, dark)
            }
        } finally {
            shell("cmd uimode night no")
        }
    }

    /** Run a shell command through the UiAutomation and drain its output. */
    private fun shell(cmd: String) {
        val pfd = InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(cmd)
        try {
            java.io.FileInputStream(pfd.fileDescriptor).use { it.readBytes() }
        } finally {
            pfd.close()
        }
    }

    /**
     * Bare palette background at the vertical gutter between the two tile
     * columns, row-1 height (84% width, 1/12 height). The old gear lane above
     * the grid was removed by UX4 §1.2 and the instrumented screenshot carries
     * no status bar, so the previous (width/20, height/30) point landed on the
     * tile-1 top-left bevel and voted light in both palettes (deterministic
     * FAIL at combo #1, run-20261208T182448Z-de71; probe run-20261208T192349Z-5cc9:
     * gutter reads #1C1B1F dark / #FFFBFE light, stable at y=200..600).
     * Dark and light backgrounds are far apart — a nearest-colour vote decides.
     */
    private fun isDarkBackground(bmp: Bitmap): Boolean {
        val px = bmp.getPixel(bmp.width * 84 / 100, bmp.height / 12)
        val dark = 0xFF1C1B1F.toInt()
        val light = 0xFFFFFBFE.toInt()
        fun dist(c: Int, t: Int): Int {
            val dr = ((c shr 16) and 0xFF) - ((t shr 16) and 0xFF)
            val dg = ((c shr 8) and 0xFF) - ((t shr 8) and 0xFF)
            val db = (c and 0xFF) - (t and 0xFF)
            return dr * dr + dg * dg + db * db
        }
        bmp.recycle()
        return dist(px, dark) < dist(px, light)
    }
}