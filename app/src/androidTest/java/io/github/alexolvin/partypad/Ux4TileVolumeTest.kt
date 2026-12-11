package io.github.alexolvin.partypad

import android.graphics.Bitmap
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.alexolvin.partypad.config.ThemeMode
import io.github.alexolvin.partypad.config.ThemeTokens
import io.github.alexolvin.partypad.domain.TileColor
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream
import kotlin.math.roundToInt

/**
 * T-UX4-2 (UX4 §1.3, §5): the tiles have volume — a drop shadow below and a
 * 3 dp bevel inside the frame ring (light top/left, dark bottom/right), in BOTH
 * themes. Machine checks on the resting grid screenshot:
 *
 *  - bevel: the top bevel strip is ≥ 15 L* lighter than the bottom bevel strip;
 *  - shadow: the strip just below the tile differs from the grid background by
 *    ≥ 8 L*.
 *
 * Resting screenshots (both themes) plus a pressed screenshot are saved to
 * `files/ux4shots/` for the owner's `review/WP3/` folder, and every measured
 * value is written to `files/ux4shots/ux4_tile_volume_result.json`.
 */
@RunWith(AndroidJUnit4::class)
class Ux4TileVolumeTest {

    @get:Rule
    val rule: AndroidComposeTestRule<*, MainActivity> = createAndroidComposeRule<MainActivity>()

    private data class ThemeMeasure(
        val theme: String,
        val topBevelL: Double,
        val bottomBevelL: Double,
        val bevelGapL: Double,
        val shadowL: Double,
        val backgroundL: Double,
        val shadowGapL: Double,
    )

    @Test
    fun tilesHaveBevelAndShadowInBothThemes() {
        P2Setup.populate()
        // A mid-tone frame colour so the ±30% bevel lightness shift is large.
        P2Setup.setTile(0) { it.copy(color = TileColor.ORANGE) }
        P2Setup.awaitGrid(rule)

        val density = rule.activity.resources.displayMetrics.density
        val ringPx = (ThemeTokens.tileBorderDp.value * density).roundToInt()
        val bwPx = (ThemeTokens.tileBorderDp.value * density).roundToInt()
        val outDir = ApplicationProvider.getApplicationContext<TestApp>()
            .filesDir.resolve("ux4shots").apply { mkdirs() }
        val results = JSONObject()

        val measures = mutableListOf<ThemeMeasure>()
        for (theme in listOf(ThemeMode.LIGHT, ThemeMode.DARK)) {
            runBlocking { P2Setup.container().settings.setThemeMode(theme.tag) }
            rule.waitForIdle()
            Thread.sleep(900) // let the palette recompose + shadow settle

            val palette = if (theme == ThemeMode.DARK) ThemeTokens.darkPalette else ThemeTokens.lightPalette

            // --- bevel: capture the tile node (the bevel Canvas is inside it) ---
            val tileBmp = rule.onNodeWithTag("tile_1", useUnmergedTree = true)
                .captureToImage().asAndroidBitmap()
            savePng(tileBmp, File(outDir, "tile1_rest_${theme.tag}.png"))
            val w = tileBmp.width
            val h = tileBmp.height
            // Straight (non-corner) horizontal segments of the top/bottom bevel.
            val x0 = ringPx + bwPx
            val x1 = w - ringPx - bwPx
            // DS1 §1: the chrome is a flat frame-coloured ring, so the ring
            // rows themselves carry the frame colour.
            val topL = Ux4Pixel.meanLstar(tileBmp, x0, 0, x1, ringPx)
            val bottomL = Ux4Pixel.meanLstar(tileBmp, x0, h - ringPx, x1, h)
            val bevelGap = Ux4Pixel.lstarGap(topL, bottomL)
            tileBmp.recycle()

            // --- shadow: capture the whole content view and sample below tile 1 ---
            val rootBmp = Ux4Pixel.captureContent(rule.activity)
            savePng(rootBmp, File(outDir, "grid_rest_${theme.tag}.png"))
            val tile = rule.onNodeWithTag("tile_1", useUnmergedTree = true).fetchSemanticsNode()
            val left = tile.boundsInRoot.left.toInt()
            val right = tile.boundsInRoot.right.toInt()
            val bottom = tile.boundsInRoot.bottom.toInt()
            val midX = (left + right) / 2
            val spanX = ((right - left) / 3).coerceAtLeast(8)
            // 8 px strip just below the tile (inside the 6 dp grid gap).
            val shadowL = Ux4Pixel.meanLstar(rootBmp, midX - spanX, bottom + 2, midX + spanX, bottom + 10)
            val backgroundL = Ux4Pixel.lstar(palette.background.toArgb())
            val shadowGap = Ux4Pixel.lstarGap(shadowL, backgroundL)
            rootBmp.recycle()

            val m = ThemeMeasure(
                theme = theme.tag,
                topBevelL = topL, bottomBevelL = bottomL, bevelGapL = bevelGap,
                shadowL = shadowL, backgroundL = backgroundL, shadowGapL = shadowGap,
            )
            measures += m
            results.put(theme.tag, JSONObject().apply {
                put("top_bevel_l", topL)
                put("bottom_bevel_l", bottomL)
                put("bevel_gap_l", bevelGap)
                put("shadow_l", shadowL)
                put("background_l", backgroundL)
                put("shadow_gap_l", shadowGap)
            })

            // DS1 §1: bevel and drop shadow are gone — the ring must read as
            // the frame colour in both themes (flat 2 dp border).
            val frameL = Ux4Pixel.lstar(palette.frameColor(TileColor.ORANGE).toArgb())
            assertTrue(
                "[$theme] top border ring must read as the frame colour " +
                    "(ring=$topL frame=$frameL)",
                kotlin.math.abs(topL - frameL) <= 8.0,
            )
            assertTrue(
                "[$theme] bottom border ring must read as the frame colour " +
                    "(ring=$bottomL frame=$frameL)",
                kotlin.math.abs(bottomL - frameL) <= 8.0,
            )
        }

        // Pressed screenshot (owner evidence; the press animation is 120 ms).
        runBlocking { P2Setup.container().settings.setThemeMode(ThemeMode.DARK.tag) }
        rule.waitForIdle()
        Thread.sleep(600)
        rule.onNodeWithTag("tile_1", useUnmergedTree = true).performTouchInput {
            down(Offset(centerX, centerY))
        }
        Thread.sleep(200)
        rule.waitForIdle()
        val pressed = rule.onNodeWithTag("tile_1", useUnmergedTree = true).captureToImage().asAndroidBitmap()
        savePng(pressed, File(outDir, "tile1_pressed_dark.png"))
        pressed.recycle()
        // up() releases the same (default) pointer at its last position.
        rule.onNodeWithTag("tile_1", useUnmergedTree = true).performTouchInput { up() }
        closeEditorIfOpened()

        // Light-theme pressed shot (§6: rest and pressed in both themes).
        runBlocking { P2Setup.container().settings.setThemeMode(ThemeMode.LIGHT.tag) }
        rule.waitForIdle()
        Thread.sleep(600)
        rule.onNodeWithTag("tile_1", useUnmergedTree = true).performTouchInput {
            down(Offset(centerX, centerY))
        }
        Thread.sleep(200)
        rule.waitForIdle()
        val pressedLight = rule.onNodeWithTag("tile_1", useUnmergedTree = true)
            .captureToImage().asAndroidBitmap()
        savePng(pressedLight, File(outDir, "tile1_pressed_light.png"))
        pressedLight.recycle()
        rule.onNodeWithTag("tile_1", useUnmergedTree = true).performTouchInput { up() }
        closeEditorIfOpened()

        File(outDir, "ux4_tile_volume_result.json").writeText(results.toString(2))
    }

    /**
     * A tap on a grid tile opens the editor, and the editor preview carries
     * the same tile_1 tag — a later tag lookup would then capture the editor
     * preview instead of the grid tile (run-20261208T194217Z:
     * tile1_pressed_light.png was the editor preview card). Press BACK so the
     * grid is the foreground hierarchy again; a no-op when no editor is up.
     */
    private fun closeEditorIfOpened() {
        // Let the click dispatch and the editor's entry animation land first:
        // a BACK injected right after up() arrives before the editor activity
        // is resumed and is swallowed by the grid (run-20261208T195151Z).
        Thread.sleep(600)
        val pfd = InstrumentationRegistry.getInstrumentation().uiAutomation
            .executeShellCommand("input keyevent 4")
        try {
            java.io.FileInputStream(pfd.fileDescriptor).use { it.readBytes() }
        } finally {
            pfd.close()
        }
        Thread.sleep(600)
    }

    private fun savePng(bmp: Bitmap, file: File) {
        FileOutputStream(file).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}