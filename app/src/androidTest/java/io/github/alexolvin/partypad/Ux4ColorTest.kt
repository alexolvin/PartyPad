package io.github.alexolvin.partypad

import android.content.Intent
import android.graphics.Bitmap
import android.os.SystemClock
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.rules.ActivityScenarioRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.alexolvin.partypad.config.ThemeMode
import io.github.alexolvin.partypad.config.ThemeTokens
import io.github.alexolvin.partypad.domain.TileColor
import io.github.alexolvin.partypad.ui.editor.EditorActivity
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * T-UX4-3 (UX4 §2.1, WP4 §5, DS2 §3.3): the colour swatches. Checks, in the
 * editor:
 *
 *  - the `btn_color_*` circles form TWO columns of four right of the preview
 *    (DS2 §3.3) and none crosses the right screen edge (bounds from the
 *    semantics tree);
 *  - tapping a swatch persists its `color_key` to the store (read-back);
 *  - after a theme switch the preview frame equals the §2.1 table colour for
 *    the new theme (each RGB channel within ±10);
 *  - every §2.1 colour clears ≥ 3:1 contrast against its theme background
 *    (WCAG 1.4.11) — the full table is written to the result JSON for the report.
 */
@RunWith(AndroidJUnit4::class)
class Ux4ColorTest {

    @get:Rule
    val rule: AndroidComposeTestRule<ActivityScenarioRule<EditorActivity>, EditorActivity> =
        AndroidComposeTestRule(
            ActivityScenarioRule<EditorActivity>(
                Intent(ApplicationProvider.getApplicationContext(), EditorActivity::class.java)
                    .putExtra(EditorActivity.EXTRA_TILE_ID, TILE_ID),
            )
        ) { r ->
            var captured: EditorActivity? = null
            r.scenario.onActivity { captured = it }
            checkNotNull(captured) { "EditorActivity not set" }
        }

    private val ctx: TestApp get() = ApplicationProvider.getApplicationContext()

    @Test
    fun swatchesPersistSelectionAndFollowTheme() {
        awaitEditor()
        val density = rule.activity.resources.displayMetrics.density
        val screenWidth = rule.activity.resources.displayMetrics.widthPixels
        val outDir = ctx.filesDir.resolve("ux4shots").apply { mkdirs() }
        val diag = JSONObject()

        // --- bounds: DS2 §3.3 — eight circles in TWO columns of four right of
        // the preview; every column top aligned with the preview top, inside
        // the right screen edge (lefts equal within ±2 px per column) ---
        val preview = rule.onNodeWithTag(PREVIEW_TAG, useUnmergedTree = true)
            .fetchSemanticsNode()
        val previewTop = preview.boundsInRoot.top
        val swatchTags = TileColor.entries.map { "btn_color_${it.key}" }
        var maxRight = 0f
        val columns = ArrayList<MutableList<Float>>()
        for (tag in swatchTags) {
            val node = rule.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode()
            maxRight = maxOf(maxRight, node.boundsInRoot.right)
            val left = node.boundsInRoot.left
            val column = columns.firstOrNull { col ->
                abs(col.first() - left) <= 2f
            }
            if (column == null) {
                columns.add(mutableListOf(left))
            } else {
                column.add(left)
            }
        }
        val columnTops = columns.map { column ->
            swatchTags
                .map { rule.onNodeWithTag(it, useUnmergedTree = true).fetchSemanticsNode() }
                .filter { abs(it.boundsInRoot.left - column.first()) <= 2f }
                .map { it.boundsInRoot.top }
                .sorted()
        }
        diag.put("screen_width_px", screenWidth.toDouble())
            .put("max_swatch_right_px", maxRight.toDouble())
            .put("preview_top_px", previewTop.toDouble())
            .put("swatch_columns", columns.size)
            .put("swatch_column_tops_px", columnTops.map { it.map { t -> t.toDouble() } })
        assertTrue("a swatch crosses the right screen edge ($maxRight > $screenWidth)", maxRight <= screenWidth)
        assertTrue(
            "the swatches are not in ${ThemeTokens.editorColorColumns} columns (${columns.size})",
            columns.size == ThemeTokens.editorColorColumns,
        )
        assertTrue(
            "a column does not hold ${ThemeTokens.editorColorSlots} circles " +
                "(sizes ${columns.map { it.size }})",
            columns.all { it.size == ThemeTokens.editorColorSlots },
        )
        for (tops in columnTops) {
            assertTrue(
                "a column is not stacked vertically (tops $tops)",
                tops.zipWithNext().all { (a, b) -> b - a > 2f },
            )
            assertTrue(
                "a column top ${tops.first()} must align with the preview top $previewTop",
                tops.first() >= previewTop - 4f && tops.first() <= previewTop + 4f,
            )
        }

        // --- selection persists to the store ---
        rule.onNodeWithTag("btn_color_orange", useUnmergedTree = true).performClick()
        val persisted = awaitColor(TileColor.ORANGE)
        diag.put("persisted_color", persisted.name)
        assertTrue("selection persisted as ${persisted.name}, expected ORANGE", persisted == TileColor.ORANGE)

        // --- theme switch: preview frame = §2.1 table colour (±10 per channel) ---
        val ringPx = (ThemeTokens.tileBorderDp.value * density).roundToInt()
        for (theme in listOf(ThemeMode.DARK, ThemeMode.LIGHT)) {
            runBlocking { ctx.container.settings.setThemeMode(theme.tag) }
            rule.waitForIdle()
            Thread.sleep(900)
            val expected = if (theme == ThemeMode.DARK) ThemeTokens.darkPalette else ThemeTokens.lightPalette
            // §6 owner material: the whole editor (colour grid, minimap, track
            // block), not the preview-node crop the frame check below samples.
            val full = Ux4Pixel.captureContent(rule.activity)
            savePng(full, File(outDir, "editor_${theme.tag}.png"))
            full.recycle()
            val bmp = rule.onNodeWithTag(PREVIEW_TAG, useUnmergedTree = true)
                .captureToImage().asAndroidBitmap()
            // Middle of the left border ring = the gradient's middle stop = the token.
            val pixel = bmp.getPixel(ringPx / 2, bmp.height / 2)
            bmp.recycle()
            val exp = expected.frameColor(TileColor.ORANGE).toArgb()
            val dR = abs(((pixel shr 16) and 0xFF) - ((exp shr 16) and 0xFF))
            val dG = abs(((pixel shr 8) and 0xFF) - ((exp shr 8) and 0xFF))
            val dB = abs((pixel and 0xFF) - (exp and 0xFF))
            diag.put("frame_${theme.tag}", JSONObject()
                .put("sampled", "0x${Integer.toHexString(pixel)}")
                .put("expected", "0x${Integer.toHexString(exp)}")
                .put("dR", dR).put("dG", dG).put("dB", dB))
            assertTrue(
                "[$theme] preview frame must match §2.1 violet within ±10/channel " +
                    "(sampled 0x${Integer.toHexString(pixel)}, expected 0x${Integer.toHexString(exp)})",
                dR <= 10 && dG <= 10 && dB <= 10,
            )
        }

        // --- contrast table: every colour vs its theme background ≥ 3:1 ---
        val contrast = JSONObject()
        for (theme in listOf(ThemeMode.LIGHT, ThemeMode.DARK)) {
            val palette = if (theme == ThemeMode.DARK) ThemeTokens.darkPalette else ThemeTokens.lightPalette
            val bg = palette.background.toArgb()
            val row = JSONObject()
            for (color in TileColor.entries) {
                val ratio = Ux4Pixel.contrastRatio(palette.frameColor(color).toArgb(), bg)
                row.put(color.key, ratio)
                assertTrue(
                    "[$theme] ${color.key} contrast $ratio must be ≥ 3:1",
                    ratio >= 3.0,
                )
            }
            contrast.put(theme.tag, row)
        }
        diag.put("contrast", contrast)
        File(outDir, "ux4_color_result.json").writeText(diag.toString(2))
    }

    private fun awaitEditor() {
        val deadline = SystemClock.elapsedRealtime() + 10000
        while (SystemClock.elapsedRealtime() < deadline) {
            rule.waitForIdle()
            if (rule.onAllNodesWithTag("btn_color_blue", useUnmergedTree = true)
                .fetchSemanticsNodes().isNotEmpty()
            ) {
                rule.waitForIdle()
                return
            }
            Thread.sleep(100)
        }
        throw AssertionError("editor swatches never appeared")
    }

    private fun awaitColor(expected: TileColor): TileColor {
        val deadline = SystemClock.elapsedRealtime() + 5000
        var last: TileColor? = null
        while (SystemClock.elapsedRealtime() < deadline) {
            val t = runBlocking { ctx.container.tileRepository.loadAll().first { it.id == TILE_ID } }
            last = t.color
            if (t.color == expected) return t.color
            Thread.sleep(100)
        }
        throw AssertionError("color not persisted: last=$last expected=$expected")
    }

    private fun savePng(bmp: Bitmap, file: File) {
        FileOutputStream(file).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    companion object {
        /** A fixture tile from [TestFixtures.knownTiles28] (position 0); reusing
         *  it avoids a second row at the same position (unique index). */
        const val TILE_ID = "id-0"

        /** The editor preview is tagged with the tile's 1-based position. */
        const val PREVIEW_TAG = "tile_1"

        @BeforeClass
        @JvmStatic
        fun seedTile() {
            val ctx = ApplicationProvider.getApplicationContext<TestApp>()
            ctx.container.seed()
        }
    }
}