package io.github.alexolvin.partypad

import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.compose.ui.test.onNodeWithTag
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
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * U2-4 (TZ addendum UX1, UX2 §3.1.2 rework): dragging the Start/End handles
 * writes the draft (single source of truth) and the change is persisted to the
 * DB immediately — there is no Save button any more, so the verification reads
 * the store instead of the (removed) Start/End fields.
 *
 * The fixture is a 10 s track ([ASSET]) and the canvas is kept at FIT zoom (no
 * gesture is injected), so the viewport is derived from geometry exactly the
 * way the canvas derives it. Two design points make the strict field/DB
 * equality robust on device:
 *  - Resolution: at fit zoom 1 px ≈ 10 ms on the wall device, so the ~1 px
 *    shortfall of an injected swipe's final move (observed 2026-12-06: the
 *    field landed one snap step below the geometry prediction on the 120 s
 *    track, where 1 px ≈ 121 ms > the 100 ms snap step) stays far inside the
 *    0.1 s snap cell.
 *  - Cell centre: the drag distance is computed from the measured pxPerMs so
 *    the pre-snap target lands within ~15 ms of an exact snap multiple
 *    ([NOMINAL_MOVE_START_MS]/[NOMINAL_MOVE_END_MS] from the handles), i.e.
 *    the centre of a 100 ms cell — no landing error can flip the snapped
 *    result. The measured handle span is recorded in the diagnostics as a
 *    fit-zoom sanity check (it must equal the geometry prediction).
 */
@RunWith(AndroidJUnit4::class)
class U2DragTest {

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
    fun dragHandlesUpdateFieldsAndDatabase() {
        val uri = Uri.fromFile(File(ctx.filesDir, "audio/$ASSET")).toString()
        awaitPeaks(uri)
        rule.waitForIdle()

        val canvas = rule.onNodeWithTag("waveform_canvas")
        // The editor is a scrollable form and the waveform block starts below
        // the fold (field_start measured at t=3100px on a 2400px screen);
        // injected touches on off-screen nodes hit nothing, so every target
        // is scrolled into view before it is driven.
        canvas.performScrollTo()
        rule.waitForIdle()
        val widthPx = canvas.fetchSemanticsNode().boundsInRoot.width.toFloat()
        // displayMetrics.density of the application Resources can read as 0 in
        // the instrumented process (the whole viewport then collapses: NaN px
        // to ms -> 0 expected, 0 px drag delta -> tap instead of swipe). The
        // activity's Resources carry the configuration the UI is laid out with.
        val density = rule.activity.resources.displayMetrics.density
        val ctxDensity = ctx.resources.displayMetrics.density
        check(density > 0f && ctxDensity > 0f && widthPx > 0f && widthPx.isFinite()) {
            "bad viewport inputs: widthPx=$widthPx density=$density ctxDensity=$ctxDensity"
        }
        val widthDp = widthPx.toDouble() / density
        // No gesture is injected, so the canvas sits at fit zoom (its
        // `zoomPxPerMs` is null): the viewport is derived from geometry exactly
        // the way the canvas derives it. The 2026-12-06 run proved an injected
        // pinch does not drive `detectTransformGestures` in the instrumented
        // process, so a gesture-based zoom prediction is not a reliable lever.
        val fitVp = WaveformGeometry.Viewport(widthDp, DURATION_MS, 0.0, 0.0)
        val pxPerMs = WaveformGeometry.minPxPerMs(fitVp)
        val vp = fitVp.copy(
            pxPerMs = pxPerMs,
            scrollMs = WaveformGeometry.clampScroll(fitVp.copy(pxPerMs = pxPerMs)),
        )
        // Fit-zoom sanity: the handle span in px = (END - START) * pxPerMs *
        // density — both drag targets carry the same grab-band offset, so the
        // left edges cancel it. Recorded so an unexpected canvas state is
        // visible in the diagnostics.
        val handleStart = rule.onNodeWithTag("handle_start")
        val handleEnd = rule.onNodeWithTag("handle_end")
        handleStart.performScrollTo()
        rule.waitForIdle()
        val startLeft = handleStart.fetchSemanticsNode().boundsInRoot.left
        val endLeft = handleEnd.fetchSemanticsNode().boundsInRoot.left
        val spanPx = (endLeft - startLeft).toFloat()
        val expectedSpanPx = (END_MS - START_MS) * pxPerMs * density
        check(spanPx > 0f && spanPx.isFinite()) {
            "handle_end not right of handle_start: " +
                "spanPx=$spanPx startLeft=$startLeft endLeft=$endLeft"
        }
        val diag = JSONObject()
            .put("width_px", widthPx.toDouble())
            .put("density", density)
            .put("ctx_density", ctxDensity)
            .put("width_dp", widthDp)
            .put("start_left", startLeft)
            .put("end_left", endLeft)
            .put("span_px", spanPx.toDouble())
            .put("expected_span_px", expectedSpanPx.toDouble())
            .put("px_per_ms", pxPerMs)
            .put("canvas_top", canvas.fetchSemanticsNode().boundsInRoot.top)

        // The drag distance in px is derived from the measured pxPerMs so the
        // pre-snap target lands on an exact snap multiple (the centre of a
        // 100 ms cell) whatever the device geometry: a ±1 px landing shortfall
        // then moves the target ≤ ~15 ms and cannot flip the snapped result.
        val dxStartPx = Math.round(
            NOMINAL_MOVE_START_MS * pxPerMs * density,
        ).toInt()
        handleStart.performTouchInput {
            swipe(
                start = Offset(width / 2f, height / 2f),
                end = Offset(width / 2f + dxStartPx, height / 2f),
            )
        }
        rule.waitForIdle()
        val expStart = WaveformGeometry.clampStart(
            WaveformGeometry
                .pxToMs(vp, WaveformGeometry.msToPx(vp, START_MS) + dxStartPx / density)
                .toLong(),
            END_MS, DURATION_MS,
        )
        diag.put("dx_start_px", dxStartPx)
            .put("exp_start", expStart)
        writeDiag(diag)
        // UX2 §3.1.2: the clip change writes the store immediately; poll until
        // the persisted row carries the predicted start.
        val afterStart = awaitClip(expStart, END_MS)
        diag.put("db_start_after_drag", afterStart.startMs)
        writeDiag(diag)

        val dxEndPx = Math.round(
            NOMINAL_MOVE_END_MS * pxPerMs * density,
        ).toInt()
        handleEnd.performScrollTo()
        rule.waitForIdle()
        handleEnd.performTouchInput {
            swipe(
                start = Offset(width / 2f, height / 2f),
                end = Offset(width / 2f + dxEndPx, height / 2f),
            )
        }
        rule.waitForIdle()
        val expEnd = WaveformGeometry.clampEnd(
            WaveformGeometry
                .pxToMs(vp, WaveformGeometry.msToPx(vp, END_MS) + dxEndPx / density)
                .toLong(),
            expStart, DURATION_MS,
        )
        diag.put("dx_end_px", dxEndPx)
            .put("exp_end", expEnd)
        writeDiag(diag)
        val saved = awaitClip(expStart, expEnd)
        writeDiag(diag.put("db_start", saved.startMs).put("db_end", saved.endMs))
    }

    /** Polls the store until the tile carries [startMs]/[endMs] (instant write). */
    private fun awaitClip(startMs: Long, endMs: Long): Tile {
        val deadline = SystemClock.elapsedRealtime() + CLIP_TIMEOUT_MS
        var last: Tile? = null
        while (SystemClock.elapsedRealtime() < deadline) {
            val t = runBlocking {
                ctx.container.tileRepository.loadAll().first { it.id == TILE_ID }
            }
            if (t.startMs == startMs && t.endMs == endMs) return t
            last = t
            Thread.sleep(100)
        }
        throw AssertionError(
            "clip not persisted: last start=${last?.startMs} end=${last?.endMs}, " +
                "expected start=$startMs end=$endMs",
        )
    }

    /** The diagnostic/result JSON, rewritten before each assert so a failure
     *  still leaves the viewport numbers and the field states on the device. */
    private fun writeDiag(diag: JSONObject) {
        File(ctx.filesDir, "u2_drag.json").writeText(diag.toString(2))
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
        const val TILE_ID = "u2-4-tile"

        /**
         * The 10 s stereo tone packaged at the assets root (tools/e2e/
         * gen_ladder_wav.py). At fit zoom it gives 1 px ≈ 10 ms on the wall
         * device, so an injected swipe's landing shortfall (≤ ~1 px) stays
         * far inside the 100 ms snap cell — see the KDoc.
         */
        const val ASSET = "ladder_test.wav"
        const val DURATION_MS = 10000L
        const val START_MS = 2000L
        const val END_MS = 8000L

        /**
         * The nominal drag distances (ms of track) the test aims at: the start
         * handle moves 2000 -> 3000 ms and the end handle 8000 -> 10000 ms,
         * both exact multiples of the 100 ms snap step. The px distance is
         * computed from the measured pxPerMs so the pre-snap target lands at
         * the centre of the cell.
         */
        const val NOMINAL_MOVE_START_MS = 1000L
        const val NOMINAL_MOVE_END_MS = 2000L
        const val PEAKS_TIMEOUT_MS = 30000L
        const val CLIP_TIMEOUT_MS = 5000L

        @BeforeClass
        @JvmStatic
        fun seedTile() {
            val ctx = ApplicationProvider.getApplicationContext<TestApp>()
            val file = File(ctx.filesDir, "audio/$ASSET")
            if (!file.exists() || file.length() == 0L) {
                file.parentFile?.mkdirs()
                // The ladder wav sits at the assets root, not under fixtures/.
                ctx.assets.open(ASSET).use { i ->
                    file.outputStream().use { o -> i.copyTo(o) }
                }
            }
            val tile = Tile(
                id = TILE_ID,
                position = 28,
                name = "U2-4",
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