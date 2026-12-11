package io.github.alexolvin.partypad

import android.content.Intent
import android.graphics.Bitmap
import android.os.SystemClock
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.rules.ActivityScenarioRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.alexolvin.partypad.config.Tunables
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

/**
 * T-UX4-5 (UX4 §2.3, §5): a tap on a scheme cell moves the tile there
 * (verified by reading the store back). UX6 §3 moved the picker next to the
 * preview, scaled to the preview height; DS2 §3.2 replaced the thumbnails
 * with numbered cells; the geometry itself (tops aligned, equal heights,
 * two-column swatches) is T-UX6-7 in [Ux6EditorLayoutTest].
 */
@RunWith(AndroidJUnit4::class)
class Ux4MiniMapTest {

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
    fun tapOnMiniMapMovesTile() {
        awaitEditor()

        // --- bounding box of the mini-map cells (geometry: T-UX6-7) ---
        var minTop = Float.MAX_VALUE
        var maxBottom = 0f
        var cellCount = 0
        for (pos in 1..Tunables.totalTiles) {
            val nodes = rule.onAllNodesWithTag("poscell_$pos", useUnmergedTree = true)
                .fetchSemanticsNodes()
            for (n in nodes) {
                minTop = minOf(minTop, n.boundsInRoot.top)
                maxBottom = maxOf(maxBottom, n.boundsInRoot.bottom)
                cellCount++
            }
        }
        assertTrue("no mini-map cells found", cellCount > 0)
        val diag = JSONObject()
            .put("mini_map_height_px", (maxBottom - minTop).toDouble())
            .put("cell_count", cellCount)
        File(ctx.filesDir, "ux4shots").mkdirs()
        File(ctx.filesDir, "ux4_minimap_result.json").writeText(diag.toString(2))

        // --- editor screenshot for review/WP3/ ---
        val bmp = Ux4Pixel.captureContent(rule.activity)
        FileOutputStream(File(ctx.filesDir.resolve("ux4shots"), "editor_minimap.png"))
            .use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bmp.recycle()

        // --- tap a cell moves the tile (read-back from the store) ---
        val before = runBlocking { ctx.container.tileRepository.loadAll().first { it.id == TILE_ID } }
        val targetPos = 3 // poscell_3 => 1-based position 3 => 0-based target 2
        val targetPos0 = targetPos - 1
        assertTrue(
            "tile must start elsewhere (position=${before.position})",
            before.position != targetPos0,
        )
        val cell = rule.onNodeWithTag("poscell_$targetPos", useUnmergedTree = true)
        cell.performScrollTo()
        rule.waitForIdle()
        cell.performClick()
        val moved = awaitPosition(targetPos0)
        assertTrue(
            "tile moved to position ${moved.position}, expected $targetPos0",
            moved.position == targetPos0,
        )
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
        const val TILE_ID = "id-0"
    }
}