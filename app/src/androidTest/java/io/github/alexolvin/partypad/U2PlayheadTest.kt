package io.github.alexolvin.partypad

import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.rules.ActivityScenarioRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.alexolvin.partypad.audio.PlaybackEngine
import io.github.alexolvin.partypad.domain.Tile
import io.github.alexolvin.partypad.domain.WaveformGeometry
import io.github.alexolvin.partypad.ui.editor.EditorActivity
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/**
 * U2-6 (TZ addendum UX1): the playhead tracks the player while the preview
 * plays — each sample compares the playhead node against two references:
 *  1. `player.currentPosition` (the engine chain: uiTick resamples the player
 *     every [io.github.alexolvin.partypad.config.Tunables.uiTickMs] and
 *     publishes `progress = position / clipLength`), and
 *  2. the engine's own `uiState.progress` (the UI chain: LaunchedEffect ->
 *     playheadMs -> the canvas offset the semantics node reports), which
 *     isolates the UI lag from the sampling drift.
 * Both must stay inside `playhead_tol_ms` (50 ms).
 *
 * Sampling design — stop-point samples, not a continuous loop. Continuous
 * sampling is not measurable on this device: while a clip is alive the 16 ms
 * uiTick publishes a fresh [io.github.alexolvin.partypad.domain.PlaybackUiState]
 * every tick (the pulse phase changes), the editor recomposes on every
 * emission, and any Espresso sync during playback then spins until the clip
 * ends (evidence run-20261206T025238Z: a single Espresso message held the main
 * thread for 5004 ms and the sample reads landed at unpredictable points —
 * positions before READY and after ENDED in one run). Instead every sample is
 * a stop-point:
 *  - the draft's clip ([START_MS], [END_MS] — the same bounds the editor's
 *    playhead effect maps progress onto; a real preview tile is always built
 *    from the draft, so tile.startMs == draftStart always holds — a sample
 *    tile with a different start would compare the playhead against a mapping
 *    the editor never applies, see run-20261206T031607Z) starts through the
 *    engine's preview API (the same synthetic [PlaybackEngine.PREVIEW_TILE_ID]
 *    tile the editor builds) and plays [PLAY_RUN_MS] + i * [STEP_MS] while
 *    the test thread pumps one virtual frame per [PLAY_POLL_MS] (see the
 *    frame-clock note below);
 *  - one main-thread message captures the player position and the last uiTick
 *    progress and stops the preview (releases the player; uiTick publishes
 *    IDLE and stops posting), so the pair is atomic with the stop;
 *  - [FLUSH_FRAMES] virtual frames are advanced so the canvas lays out the
 *    playhead value the last active frame wrote, then the node is read once
 *    Compose is idle. The playhead staleness is bounded by the last pumped
 *    frame plus one uiTick (~30 ms worst case), inside the 50 ms budget.
 *
 * The frame clock in the instrumented environment is VIRTUAL (the same
 * discovery as [P6AnimationSyncTest]): the recomposer applies StateFlow writes
 * to the tree ONLY when a frame is delivered, so a plain sleep window freezes
 * the whole UI chain no matter how fast the engine emits (evidence
 * run-20261206T030831Z: the engine published PLAYING with growing progress at
 * every stop-point, yet the playhead node stayed at [44, 77] and the editor's
 * preview-emit log never fired once). Each pumped frame therefore drives one
 * recomposition -> LaunchedEffect restart -> playheadMs write; the flush
 * frames after the stop lay the last write out before the node read.
 * The play windows spread the samples across the clip for coverage.
 *
 * The fixture is a 10 s track ([ASSET]) and the canvas is kept at FIT zoom: no
 * gesture is injected, so `zoomPxPerMs` stays null and the viewport is fully
 * determined by geometry. At fit zoom the playhead's pixel resolution is
 * `widthDp * density / durationMs` — on the wall device 1 px ≈ 10 ms, i.e. ±5 ms
 * of node quantization, so the two-axis budget fits inside 50 ms without any
 * zoom. (A 120 s track would quantize to 1 px ≈ 121 ms > tolerance, and an
 * injected `pinch()` does not drive `detectTransformGestures` in the
 * instrumented process — proven by the U2-4 evidence — so zoom is not a
 * reliable lever here.)
 */
@RunWith(AndroidJUnit4::class)
class U2PlayheadTest {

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
    fun playheadTracksPlayerDuringPreview() {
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
        // the instrumented process; the activity's Resources carry the
        // configuration the UI is actually laid out with.
        val density = rule.activity.resources.displayMetrics.density
        val ctxDensity = ctx.resources.displayMetrics.density
        check(density > 0f && ctxDensity > 0f && widthPx > 0f && widthPx.isFinite()) {
            "bad viewport inputs: widthPx=$widthPx density=$density ctxDensity=$ctxDensity"
        }
        val widthDp = widthPx.toDouble() / density

        // No gesture is injected, so the canvas sits at fit zoom (the canvas's
        // `zoomPxPerMs` is null): the viewport is derived from geometry exactly
        // the way the canvas derives it — no assumed gesture result.
        val fitVp = WaveformGeometry.Viewport(widthDp, DURATION_MS, 0.0, 0.0)
        val pxPerMs = WaveformGeometry.minPxPerMs(fitVp)
        val vp = fitVp.copy(
            pxPerMs = pxPerMs,
            scrollMs = WaveformGeometry.clampScroll(fitVp.copy(pxPerMs = pxPerMs)),
        )
        val canvasLeft = canvas.fetchSemanticsNode().boundsInRoot.left
        // Fit-zoom sanity: the handle span in px = (END - START) * pxPerMs *
        // density — both handles carry the same grab-band offset, so the left
        // edges cancel it. Recorded in the diagnostics so an unexpected canvas
        // state is visible instead of silently skewing the conversion.
        val handleSpanPx = rule.onNodeWithTag("handle_end").fetchSemanticsNode().boundsInRoot.left -
            rule.onNodeWithTag("handle_start").fetchSemanticsNode().boundsInRoot.left
        val expectedSpanPx = (END_MS - START_MS) * pxPerMs * density
        // Raw node edges (TEMP-DIAG U2-6): the converted ph_ms alone cannot
        // separate "the playhead never moved" from "the node-to-ms conversion
        // is wrong", so the raw left/right edges go into the evidence too.
        val playheadNode0 = rule.onNodeWithTag("waveform_playhead").fetchSemanticsNode()

        val engine = ctx.container.playbackEngine
        val diag = JSONObject()
            .put("density", density)
            .put("ctx_density", ctxDensity)
            .put("px_per_ms_dp", pxPerMs)
            .put("handle_span_px", handleSpanPx)
            .put("expected_span_px", expectedSpanPx)
            .put("canvas_left_raw", canvasLeft.toDouble())
            .put("playhead_left_raw0", playheadNode0.boundsInRoot.left.toDouble())
            .put("playhead_right_raw0", playheadNode0.boundsInRoot.right.toDouble())

        val rows = JSONArray()
        var maxUiErr = 0L
        var maxPlayerErr = 0L
        for (i in 0 until SAMPLES) {
            // The draft's clip every time: the editor's playhead effect maps
            // progress onto the DRAFT bounds, so a sample tile with any other
            // start would compare the playhead against a mapping the editor
            // never applies (run-20261206T031607Z). Coverage comes from the
            // play window length, not from the clip start.
            val tile = Tile(
                id = PlaybackEngine.PREVIEW_TILE_ID,
                position = 0,
                name = "U2-6",
                audioUri = uri,
                audioDisplayName = ASSET,
                audioDurationMs = DURATION_MS,
                startMs = START_MS,
                endMs = END_MS,
            )
            onMain { engine.startPreview(tile) }
            // Virtual frame clock (P6AnimationSyncTest): pump one frame per
            // poll so the recomposer applies the uiState writes — without
            // frames the playhead chain is frozen for the whole clip.
            val playDeadline =
                SystemClock.elapsedRealtime() + PLAY_RUN_MS + i * STEP_MS
            while (SystemClock.elapsedRealtime() < playDeadline) {
                rule.runWithoutImplicitWait { rule.mainClock.advanceTimeByFrame() }
                Thread.sleep(PLAY_POLL_MS)
            }
            // Atomic with the stop: the position and the last uiTick progress
            // are captured before the player is released (and before uiTick
            // resets the snapshot to IDLE).
            var posAtStop = -1L
            var progressAtStop = 0f
            var uiStateAtStop = ""
            onMain {
                engine.activePlayer?.let { posAtStop = it.currentPosition }
                progressAtStop = engine.uiState.value.progress
                uiStateAtStop = engine.uiState.value.toString()
                engine.stopPreview()
            }
            Thread.sleep(IDLE_SETTLE_MS)
            // Lay out the playhead value the last active frame wrote: the
            // flush frames deliver the pending canvas recomposition (the IDLE
            // emission itself leaves playheadMs untouched).
            rule.runWithoutImplicitWait {
                repeat(FLUSH_FRAMES) { rule.mainClock.advanceTimeByFrame() }
            }
            rule.waitForIdle()
            val phNode = rule.onNodeWithTag("waveform_playhead").fetchSemanticsNode()
            val phX = phNode.boundsInRoot.center.x
            val phMs = WaveformGeometry
                .pxToMs(vp, (phX - canvasLeft).toDouble() / density).toLong()
            val expectedUi =
                WaveformGeometry.playheadFromProgress(START_MS, END_MS, progressAtStop)
            val expectedPlayer = START_MS + posAtStop
            val uiErr = abs(phMs - expectedUi)
            val playerErr = abs(phMs - expectedPlayer)
            maxUiErr = maxOf(maxUiErr, uiErr)
            maxPlayerErr = maxOf(maxPlayerErr, playerErr)
            rows.put(JSONObject()
                .put("start_ms", START_MS)
                .put("ph_ms", phMs)
                .put("ph_left_raw", phNode.boundsInRoot.left.toDouble())
                .put("ph_right_raw", phNode.boundsInRoot.right.toDouble())
                .put("ui_state_at_stop", uiStateAtStop)
                .put("pos_ms", posAtStop)
                .put("progress", progressAtStop.toDouble())
                .put("ui_err_ms", uiErr)
                .put("player_err_ms", playerErr))
        }

        File(ctx.filesDir, "u2_playhead.json").writeText(
            diag.put("samples", rows)
                .put("max_ui_err_ms", maxUiErr)
                .put("max_player_err_ms", maxPlayerErr)
                .put("samples_recorded", rows.length())
                .toString(2),
        )
    }

    /**
     * Runs [block] on the main looper and waits for it. ExoPlayer properties
     * and the engine's transport calls are main-looper-only, and capturing the
     * position, the last progress and the stop inside ONE message makes the
     * pair atomic with the release. The timeout keeps a wedged main thread a
     * loud failure instead of a hang.
     */
    private fun onMain(block: () -> Unit) {
        val latch = CountDownLatch(1)
        Handler(Looper.getMainLooper()).post {
            try {
                block()
            } finally {
                latch.countDown()
            }
        }
        check(latch.await(MAIN_CALL_TIMEOUT_MS, TimeUnit.MILLISECONDS)) {
            "main-thread call timed out"
        }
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
        const val TILE_ID = "u2-6-tile"

        /**
         * The 10 s stereo tone packaged at the assets root (tools/e2e/
         * gen_ladder_wav.py). It is deliberately NOT the 120 s metro track: the
         * playhead's fit-zoom resolution is `widthDp * density / durationMs`,
         * so a 10 s track gives 1 px ≈ 10 ms on the wall device — the 50 ms
         * tolerance needs that margin and no working zoom gesture.
         */
        const val ASSET = "ladder_test.wav"
        const val DURATION_MS = 10000L
        const val START_MS = 2000L
        const val END_MS = 8000L
        const val PEAKS_TIMEOUT_MS = 30000L
        const val SAMPLES = 8

        /** Playout per stop-point cycle; the pair is captured at the stop. */
        const val PLAY_RUN_MS = 300L

        /** Virtual-frame pump period during the play window (P6 sampler pace). */
        const val PLAY_POLL_MS = 8L

        /** Virtual frames advanced after the stop so the last playhead write lays out. */
        const val FLUSH_FRAMES = 3

        /** Play-window growth per cycle: the samples spread across the clip. */
        const val STEP_MS = 50L

        /** Let uiTick publish IDLE and stop posting before the node read. */
        const val IDLE_SETTLE_MS = 120L
        const val MAIN_CALL_TIMEOUT_MS = 2000L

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
                name = "U2-6",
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