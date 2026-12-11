package io.github.alexolvin.partypad

import android.content.Intent
import android.os.SystemClock
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.rules.ActivityScenarioRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.alexolvin.partypad.config.ThemeMode
import io.github.alexolvin.partypad.config.ThemeTokens
import io.github.alexolvin.partypad.config.Tunables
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

/**
 * T-UX6-7 (UX6 §3, WP5, DS2 §3.2–3.3): the editor layout — the preview and
 * the scheme grid side by side with the tops aligned (preview top = scheme
 * top ±2 px) and the scheme scaled to the preview height (heights equal
 * ±2 px); the eight colour circles in TWO columns of four right of the
 * preview (none past the right screen edge); and a tap on a scheme cell moves
 * the tile (DB read-back). Both themes, screenshots written to
 * `files/ux6shots/` for review/WP5/.
 */
@RunWith(AndroidJUnit4::class)
class Ux6EditorLayoutTest {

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
    fun layoutMatchesSpecInBothThemes() {
        awaitEditor()
        val screenWidth = rule.activity.resources.displayMetrics.widthPixels
        val outDir = ctx.filesDir.resolve("ux6shots").apply { mkdirs() }
        val diag = JSONObject()

        for (theme in listOf(ThemeMode.DARK, ThemeMode.LIGHT)) {
            runBlocking { ctx.container.settings.setThemeMode(theme.tag) }
            rule.waitForIdle()
            Thread.sleep(900)

            // --- preview vs mini-map: tops aligned, heights equal (±2 px) ---
            val preview = rule.onNodeWithTag(PREVIEW_TAG, useUnmergedTree = true)
                .fetchSemanticsNode()
            var mapTop = Float.MAX_VALUE
            var mapBottom = 0f
            var cells = 0
            for (pos in 1..Tunables.totalTiles) {
                for (n in rule.onAllNodesWithTag("poscell_$pos", useUnmergedTree = true)
                    .fetchSemanticsNodes()
                ) {
                    mapTop = minOf(mapTop, n.boundsInRoot.top)
                    mapBottom = maxOf(mapBottom, n.boundsInRoot.bottom)
                    cells++
                }
            }
            assertTrue("no mini-map cells found", cells > 0)
            val previewTop = preview.boundsInRoot.top
            val previewHeight = preview.boundsInRoot.height
            val mapHeight = mapBottom - mapTop
            val dTop = abs(previewTop - mapTop)
            val dHeight = abs(previewHeight - mapHeight)

            // --- DS2 §3.3: eight circles in TWO columns right of the preview,
            // none past the right screen edge ---
            val swatchColumns = ArrayList<Float>()
            var swatchRight = 0f
            for (color in TileColor.entries) {
                val node = rule.onNodeWithTag("btn_color_${color.key}", useUnmergedTree = true)
                    .fetchSemanticsNode()
                swatchRight = maxOf(swatchRight, node.boundsInRoot.right)
                val left = node.boundsInRoot.left
                if (swatchColumns.none { abs(it - left) <= 2f }) swatchColumns.add(left)
            }
            diag.put(theme.tag, JSONObject()
                .put("preview_top_px", previewTop.toDouble())
                .put("mini_map_top_px", mapTop.toDouble())
                .put("top_delta_px", dTop.toDouble())
                .put("preview_height_px", previewHeight.toDouble())
                .put("mini_map_height_px", mapHeight.toDouble())
                .put("height_delta_px", dHeight.toDouble())
                .put("swatch_columns", swatchColumns.size)
                .put("max_swatch_right_px", swatchRight.toDouble())
                .put("screen_width_px", screenWidth.toDouble())
                .put("cell_count", cells))
            assertTrue(
                "[$theme] preview top $previewTop vs mini-map top $mapTop (delta $dTop > 2)",
                dTop <= 2f,
            )
            assertTrue(
                "[$theme] preview height $previewHeight vs mini-map height $mapHeight " +
                    "(delta $dHeight > 2)",
                dHeight <= 2f,
            )
            assertTrue(
                "[$theme] the colour circles are not in " +
                    "${ThemeTokens.editorColorColumns} columns (${swatchColumns.size})",
                swatchColumns.size == ThemeTokens.editorColorColumns,
            )
            assertTrue(
                "[$theme] a circle crosses the right screen edge ($swatchRight > $screenWidth)",
                swatchRight <= screenWidth,
            )

            val bmp = Ux4Pixel.captureContent(rule.activity)
            FileOutputStream(File(outDir, "editor_layout_${theme.tag}.png"))
                .use { bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
            bmp.recycle()
        }
        File(outDir, "t-ux6-7-result.json").writeText(diag.toString(2))

        // --- tap on the mini-map moves the tile (read-back from the store) ---
        val before = runBlocking { ctx.container.tileRepository.loadAll().first { it.id == TILE_ID } }
        assertTrue("tile must start elsewhere (position=${before.position})", before.position != MOVE_TO)
        rule.onNodeWithTag("poscell_${MOVE_TO + 1}", useUnmergedTree = true).performClick()
        val moved = awaitPosition(MOVE_TO)
        assertTrue("tile moved to position ${moved.position}, expected $MOVE_TO", moved.position == MOVE_TO)
        // Restore the fixture position so the shared in-memory DB stays clean
        // for the classes that run after this one.
        rule.onNodeWithTag("poscell_${before.position + 1}", useUnmergedTree = true).performClick()
        val restored = awaitPosition(before.position)
        assertTrue("tile restored to ${restored.position}", restored.position == before.position)
    }

    private fun awaitEditor() {
        val deadline = SystemClock.elapsedRealtime() + 10000
        while (SystemClock.elapsedRealtime() < deadline) {
            rule.waitForIdle()
            if (rule.onAllNodesWithTag("poscell_1", useUnmergedTree = true)
                .fetchSemanticsNodes().isNotEmpty()
            ) {
                rule.waitForIdle()
                return
            }
            Thread.sleep(100)
        }
        throw AssertionError("editor mini-map never appeared")
    }

    private fun awaitPosition(expected: Int): io.github.alexolvin.partypad.domain.Tile {
        val deadline = SystemClock.elapsedRealtime() + 5000
        var last: io.github.alexolvin.partypad.domain.Tile? = null
        while (SystemClock.elapsedRealtime() < deadline) {
            val t = runBlocking { ctx.container.tileRepository.loadAll().first { it.id == TILE_ID } }
            last = t
            if (t.position == expected) return t
            Thread.sleep(100)
        }
        throw AssertionError("position not persisted: last=${last?.position} expected=$expected")
    }

    companion object {
        /** A fixture tile away from position 0 so [Ux4MiniMapTest]'s id-0
         *  assertions stay untouched; restored after the tap-move check. */
        const val TILE_ID = "id-3"

        /** The editor preview carries the tile's 1-based position. */
        const val PREVIEW_TAG = "tile_4"

        /** 0-based target of the mini-map tap (poscell_6). */
        const val MOVE_TO = 5

        @BeforeClass
        @JvmStatic
        fun seedTile() {
            ApplicationProvider.getApplicationContext<TestApp>().container.seed()
        }
    }
}