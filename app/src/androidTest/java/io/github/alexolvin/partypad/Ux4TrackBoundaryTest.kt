package io.github.alexolvin.partypad

import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.rules.ActivityScenarioRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.alexolvin.partypad.domain.Tile
import io.github.alexolvin.partypad.domain.WaveformGeometry
import io.github.alexolvin.partypad.ui.editor.EditorActivity
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * T-UX4-6 (UX4 §2.4, §5, DS2 §3.7–3.8): both clip boundaries move, each with
 * its own «◀ ▶» pair (±0.1 s per press,
 * [io.github.alexolvin.partypad.config.Tunables.waveformSnapMs]), and
 * «Сбросить» opens a confirm dialog (DS2 §3.8): «Отмена» keeps the bounds,
 * «Сбросить» applies start=0 / end=duration. The drag half reuses the
 * U2DragTest fit-zoom geometry so an injected swipe lands inside the snap cell
 * on any device.
 */
@RunWith(AndroidJUnit4::class)
class Ux4TrackBoundaryTest {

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
    private val diag = JSONObject()

    @Test
    fun bothBoundariesDragNudgeAndResetDialog() {
        val uri = Uri.fromFile(File(ctx.filesDir, "audio/$ASSET")).toString()
        awaitPeaks(uri)
        rule.waitForIdle()

        // Fit-zoom geometry (no pinch is injected), exactly as U2DragTest derives it.
        val canvas = rule.onNodeWithTag("waveform_canvas")
        canvas.performScrollTo()
        rule.waitForIdle()
        val widthPx = canvas.fetchSemanticsNode().boundsInRoot.width.toFloat()
        val density = rule.activity.resources.displayMetrics.density
        check(density > 0f && widthPx > 0f && widthPx.isFinite()) {
            "bad viewport: widthPx=$widthPx density=$density"
        }
        val widthDp = widthPx.toDouble() / density
        val fitVp = WaveformGeometry.Viewport(widthDp, DURATION_MS, 0.0, 0.0)
        val pxPerMs = WaveformGeometry.minPxPerMs(fitVp)
        diag.put("px_per_ms", pxPerMs).put("density", density.toDouble())

        // --- per-boundary nudge: ±0.1 s (waveformSnapMs) per press ---
        val step = SNAP_MS
        nudge("btn_nudge_start_plus", expectStart = START_MS + step)
        nudge("btn_nudge_start_minus", expectStart = START_MS)
        nudge("btn_nudge_end_plus", expectEnd = END_MS + step)
        nudge("btn_nudge_end_minus", expectEnd = END_MS)

        // --- both handles drag: each moves its own bound (the End-handle bug) ---
        val dxStart = Math.round(NOMINAL_DRAG_MS * pxPerMs * density).toInt()
        dragHandle("handle_start", dxStart)
        val startAfterDrag = awaitStartGt(START_MS)
        diag.put("start_after_drag", startAfterDrag.toDouble())

        val dxEnd = -Math.round(NOMINAL_DRAG_MS * pxPerMs * density).toInt()
        dragHandle("handle_end", dxEnd)
        val endAfterDrag = awaitEndLt(END_MS)
        diag.put("end_after_drag", endAfterDrag.toDouble())

        // --- reset -> confirm dialog: cancel keeps, confirm applies ---
        val beforeReset = runBlocking { ctx.container.tileRepository.loadAll().first { it.id == TILE_ID } }
        val preResetStart = beforeReset.startMs
        val preResetEnd = beforeReset.endMs
        rule.onNodeWithTag("btn_reset_clip", useUnmergedTree = true).performScrollTo()
        rule.waitForIdle()
        rule.onNodeWithTag("btn_reset_clip", useUnmergedTree = true).performClick()
        rule.waitForIdle()
        // DS2 §3.8: the confirm dialog appears (not a Snackbar).
        val dialogNodes = rule.onAllNodesWithTag("reset_confirm_dialog", useUnmergedTree = true)
            .fetchSemanticsNodes()
        assertTrue("the reset confirm dialog must appear", dialogNodes.isNotEmpty())

        // Cancel leaves the boundaries untouched.
        rule.onNodeWithTag("btn_reset_cancel", useUnmergedTree = true).performClick()
        rule.waitForIdle()
        val afterCancel = runBlocking { ctx.container.tileRepository.loadAll().first { it.id == TILE_ID } }
        assertEquals("cancel keeps start", preResetStart, afterCancel.startMs)
        assertEquals("cancel keeps end", preResetEnd, afterCancel.endMs)

        // Confirm applies the reset.
        rule.onNodeWithTag("btn_reset_clip", useUnmergedTree = true).performClick()
        rule.waitForIdle()
        assertTrue(
            "the dialog must appear again",
            rule.onAllNodesWithTag("reset_confirm_dialog", useUnmergedTree = true)
                .fetchSemanticsNodes().isNotEmpty(),
        )
        rule.onNodeWithTag("btn_reset_confirm", useUnmergedTree = true).performClick()
        rule.waitForIdle()
        val reset = awaitClip(0L, DURATION_MS)
        assertEquals("confirm sets start=0", 0L, reset.startMs)
        assertEquals("confirm sets end=duration", DURATION_MS, reset.endMs)

        File(ctx.filesDir, "ux4_boundaries_result.json").writeText(diag.toString(2))
    }

    /** Press a nudge button and wait for the boundary to land on [expectStart]/[expectEnd]. */
    private fun nudge(tag: String, expectStart: Long? = null, expectEnd: Long? = null) {
        val node = rule.onNodeWithTag(tag, useUnmergedTree = true)
        node.performScrollTo()
        rule.waitForIdle()
        node.performClick()
        rule.waitForIdle()
        val tile = if (expectStart != null) awaitClip(expectStart, null) else awaitClip(null, expectEnd)
        diag.put("after_$tag", JSONObject()
            .put("start", tile.startMs).put("end", tile.endMs))
    }

    private fun dragHandle(tag: String, dxPx: Int) {
        val node = rule.onNodeWithTag(tag, useUnmergedTree = true)
        node.performScrollTo()
        rule.waitForIdle()
        node.performTouchInput {
            swipe(
                start = Offset(width / 2f, height / 2f),
                end = Offset(width / 2f + dxPx, height / 2f),
            )
        }
        rule.waitForIdle()
    }

    /** Polls until the persisted start moves strictly above [baseline] (a drag landed). */
    private fun awaitStartGt(baseline: Long): Long {
        val deadline = SystemClock.elapsedRealtime() + CLIP_TIMEOUT_MS
        var last: Long? = null
        while (SystemClock.elapsedRealtime() < deadline) {
            val t = runBlocking { ctx.container.tileRepository.loadAll().first { it.id == TILE_ID } }
            last = t.startMs
            val s = t.startMs
            if (s != null && s > baseline) return s
            Thread.sleep(100)
        }
        throw AssertionError("Start drag did not raise start above $baseline (last=$last)")
    }

    /** Polls until the persisted end moves strictly below [baseline] (a drag landed). */
    private fun awaitEndLt(baseline: Long): Long {
        val deadline = SystemClock.elapsedRealtime() + CLIP_TIMEOUT_MS
        var last: Long? = null
        while (SystemClock.elapsedRealtime() < deadline) {
            val t = runBlocking { ctx.container.tileRepository.loadAll().first { it.id == TILE_ID } }
            last = t.endMs
            val e = t.endMs
            if (e != null && e < baseline) return e
            Thread.sleep(100)
        }
        throw AssertionError("End drag did not lower end below $baseline (last=$last)")
    }

    /** Polls the store until start/end match the given expectations (null = any). */
    private fun awaitClip(startMs: Long?, endMs: Long?): Tile {
        val deadline = SystemClock.elapsedRealtime() + CLIP_TIMEOUT_MS
        var last: Tile? = null
        while (SystemClock.elapsedRealtime() < deadline) {
            val t = runBlocking { ctx.container.tileRepository.loadAll().first { it.id == TILE_ID } }
            last = t
            if ((startMs == null || t.startMs == startMs) && (endMs == null || t.endMs == endMs)) {
                return t
            }
            Thread.sleep(100)
        }
        throw AssertionError(
            "clip not persisted: last start=${last?.startMs} end=${last?.endMs}, " +
                "want start=$startMs end=$endMs",
        )
    }

    private fun awaitPeaks(uri: String) {
        val deadline = SystemClock.elapsedRealtime() + PEAKS_TIMEOUT_MS
        while (SystemClock.elapsedRealtime() < deadline) {
            rule.waitForIdle()
            if (ctx.container.waveformPeaksService.peaksForLoaded(uri) != null) return
            Thread.sleep(200)
        }
    }

    companion object {
        const val TILE_ID = "ux4-bound-tile"
        const val ASSET = "ladder_test.wav"
        const val DURATION_MS = 10000L
        const val START_MS = 2000L
        const val END_MS = 8000L
        const val SNAP_MS = 100L
        const val NOMINAL_DRAG_MS = 1000L
        const val PEAKS_TIMEOUT_MS = 30000L
        const val CLIP_TIMEOUT_MS = 5000L

        @BeforeClass
        @JvmStatic
        fun seedTile() {
            val ctx = ApplicationProvider.getApplicationContext<TestApp>()
            val file = File(ctx.filesDir, "audio/$ASSET")
            if (!file.exists() || file.length() == 0L) {
                file.parentFile?.mkdirs()
                ctx.assets.open(ASSET).use { i ->
                    file.outputStream().use { o -> i.copyTo(o) }
                }
            }
            val tile = Tile(
                id = TILE_ID,
                position = 28,
                name = "UX4B",
                audioUri = Uri.fromFile(file).toString(),
                audioDisplayName = ASSET,
                audioDurationMs = DURATION_MS,
                startMs = START_MS,
                endMs = END_MS,
            )
            runBlocking { ctx.container.tileRepository.upsertAll(listOf(tile)) }
        }
    }
}