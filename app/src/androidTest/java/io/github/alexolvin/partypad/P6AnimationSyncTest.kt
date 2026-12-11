package io.github.alexolvin.partypad

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.core.content.FileProvider
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.alexolvin.partypad.config.Tunables
import io.github.alexolvin.partypad.domain.PlaybackState
import io.github.alexolvin.partypad.domain.PlaybackUiState
import io.github.alexolvin.partypad.ui.main.TileSemantics
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * T-P6-1 / T-P6-2 (TZ §7): the tile's animation overlay is driven ONLY by the
 * engine StateFlow (3.6) — this test samples the tile's semantics
 * ([TileSemantics.PlaybackStateKey], [TileSemantics.ProgressArcDegKey]) and the
 * engine [io.github.alexolvin.partypad.audio.PlaybackEngine.uiState] every ~frame
 * (200+ samples) across the whole cycle IDLE→STARTING→PLAYING→FADING→IDLE.
 *
 * Sampling design (hard-won — do not "simplify" back to a background thread):
 * every fetchSemanticsNode() call carries an IMPLICIT waitForIdle (ui-test
 * 1.12.1 bytecode: fetchSemanticsNode → AndroidTestOwner.getRoots →
 * `if (!isImplicitWaitSuppressed) waitForIdle` → EspressoLink.runUntilIdle →
 * Espresso.onIdle), and that Espresso synchronization is only supported from the
 * instrumentation thread. The first version sampled from a raw background thread;
 * the Espresso sync deadlocked there (the main thread blocked on the sync lock,
 * the test never progressed, and the instrument run hit its timeout). The second
 * version sampled from the instrumentation thread with the implicit wait active;
 * during PLAYING the overlay recomposes every UI tick, Espresso never goes idle,
 * each fetch blocked ~10 s and starved the uiTick it sampled (the cycle was
 * missed entirely). The sampler therefore wraps each fetch in the public
 * [AndroidComposeTestRule.runWithoutImplicitWait], which flips the very flag
 * getRoots checks. Suppressing the wait alone is not enough either: the test's
 * frame clock is virtual (the environment installs a TestMonotonicFrameClock),
 * so the recomposer applies engine uiState writes only when a frame is
 * delivered — an intermediate revision that only suppressed the wait left the
 * tree frozen at IDLE for the whole clip. Each sample therefore calls
 * [androidx.compose.ui.test.MainTestClock.advanceTimeByFrame] before fetching.
 * The cycle is driven by two taps POSTED to the main handler at
 * timed offsets — tap 1 after the IDLE baseline, tap 2 (the fade trigger) once
 * PLAYING is observed + [PLAY_HOLD_MS] later — and the test thread itself samples
 * the semantics every [POLL_MS] between them. Every wait is deadline-bounded;
 * phase markers go to logcat under [TAG].
 *
 * Sync rule (T-P6-1): at sample i the UI state must equal the engine state of one
 * of the last three samples (i, i-1, i-2) — the Compose pipeline adds up to ~2
 * frames of composition lag on top of the 16 ms UI tick. A parallel «играет» flag
 * in the UI would diverge PERSISTENTLY (hundreds of frames), which this rule
 * catches; a settle check additionally requires UI == engine == IDLE at the end.
 *
 * Arc rule (T-P6-2): during PLAYING the semantics arc angle must equal
 * progress * orientationFullDeg within the criteria tolerance — the test emits the
 * max/avg delta and the sample count; the HOST compares them against criteria.yaml
 * `p6.progress_arc_tol_deg` (numbers only, as in P5).
 *
 * Results are written to `filesDir/p6_sync.json` (pulled by the e2e driver).
 */
@RunWith(AndroidJUnit4::class)
class P6AnimationSyncTest {

    @get:Rule
    val rule: AndroidComposeTestRule<*, MainActivity> = createAndroidComposeRule<MainActivity>()

    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private val mainHandler = Handler(Looper.getMainLooper())

    @Test
    fun uiMirrorsEngineStateFlowAcrossFullCycle() {
        Log.i(TAG, "phase=enter")
        P2Setup.populate()
        Log.i(TAG, "phase=populated")
        val uri = safUri()
        Log.i(TAG, "phase=uri")
        P2Setup.setTile(0) { it.copy(audioUri = uri) }
        Log.i(TAG, "phase=tile_set")
        P2Setup.awaitGrid(rule)
        Log.i(TAG, "phase=setup_done")

        val engine = P2Setup.container().playbackEngine
        val tile0 = runBlocking { P2Setup.container().tileRepository.loadAll() }
            .first { it.position == 0 }

        val samples = mutableListOf<Sample>()
        val t0 = SystemClock.elapsedRealtime()

        // Tap 1 after the IDLE baseline; tap 2 is posted from the sampling loop
        // once PLAYING is observed. Both run on the main thread; the test thread
        // never blocks on it (no latch — a blocked main thread must not be able
        // to hang the test).
        mainHandler.postDelayed({ engine.onTileTap(tile0) }, IDLE_BASELINE_MS)
        Log.i(TAG, "phase=tap1_posted delay_ms=$IDLE_BASELINE_MS")

        var playingAt = -1L
        var tap2Posted = false
        var sawFading = false
        var loggedSamples = 0
        val cycleDeadline = t0 + MAX_CYCLE_MS
        while (SystemClock.elapsedRealtime() < cycleDeadline) {
            val now = SystemClock.elapsedRealtime()
            val flow = engine.uiState.value
            if (flow.state == PlaybackState.PLAYING && playingAt < 0) {
                playingAt = now
                mainHandler.postDelayed({ engine.onTileTap(tile0) }, PLAY_HOLD_MS)
                tap2Posted = true
                Log.i(TAG, "phase=playing elapsed_ms=${now - t0} tap2_posted hold_ms=$PLAY_HOLD_MS")
            }
            if (flow.state == PlaybackState.FADING) sawFading = true
            if (tap2Posted && sawFading && flow.state == PlaybackState.IDLE) {
                Log.i(TAG, "phase=cycle_done elapsed_ms=${now - t0}")
                break
            }
            sampleOnce(samples, engine)
            if (samples.size - loggedSamples >= 64) {
                loggedSamples = samples.size
                Log.i(TAG, "phase=sampling n=${samples.size} elapsed_ms=${now - t0} flow=${flow.state}")
            }
            Thread.sleep(POLL_MS)
        }

        // Settle at IDLE + guarantee the 200+ sample count (IDLE sampling is fast).
        val settleDeadline = SystemClock.elapsedRealtime() + SETTLE_MAX_MS
        while (samples.size < MIN_SAMPLES && SystemClock.elapsedRealtime() < settleDeadline) {
            sampleOnce(samples, engine)
            Thread.sleep(POLL_MS)
        }
        Thread.sleep(SETTLE_MS)
        repeat(SETTLE_FINAL_SAMPLES) {
            sampleOnce(samples, engine)
            Thread.sleep(POLL_MS)
        }
        Log.i(TAG, "phase=settle_done samples=${samples.size}")

        val rec = analyze(samples, tile0.fadeOutMs)
        emit(rec)
        assertTrue("too few samples: ${rec["samples"]}", rec["samples"] as Int >= MIN_SAMPLES)
        assertTrue("cycle IDLE->STARTING->PLAYING->FADING->IDLE not observed", rec["cycle_ok"] as Boolean)
        assertTrue(
            "UI/StateFlow mismatches: ${rec["mismatches"]} ${rec["mismatch_detail"]}",
            rec["mismatches"] as Int == 0,
        )
        assertTrue("UI did not settle at IDLE", rec["settle_ok"] as Boolean)
        assertTrue("too few PLAYING arc samples: ${rec["arc_n"]}", rec["arc_n"] as Int >= MIN_ARC_SAMPLES)
    }

    // --- sampling ------------------------------------------------------------

    private data class Sample(
        val ui: String?,
        val uiArc: Float,
        val flow: PlaybackUiState,
        val tAdvMs: Long = -1,
        val tFetchMs: Long = -1,
        val flowPre: PlaybackUiState? = null,
    )

    /**
     * One UI sample: the tile_1 semantics pair + the engine StateFlow value, read
     * back-to-back on the instrumentation thread. GridScreen tags tiles with
     * position+1 (the on-screen «1»), so position 0 of the 0-based fixture is
     * tag tile_1 — the same tile tap 1 binds the audio to.
     *
     * The fetch runs inside [AndroidComposeTestRule.runWithoutImplicitWait]: while
     * a clip plays, the UI tick recomposes the overlay every frame, so Espresso
     * never goes idle and the implicit waitForIdle inside fetchSemanticsNode
     * (ui-test 1.12.1 bytecode: fetchSemanticsNode → AndroidTestOwner.getRoots →
     * `if (!isImplicitWaitSuppressed) waitForIdle`) blocks the sampler for seconds
     * and starves the main-thread uiTick it is meant to observe. Suppressing the
     * implicit wait keeps sampling non-blocking; the semantics read is still posted
     * to the main thread (runOnUiThread inside getAllSemanticsNodes), so the tree
     * stays coherent — at worst one composition frame stale, which [WINDOW] allows.
     */
    private fun sampleOnce(
        samples: MutableList<Sample>,
        engine: io.github.alexolvin.partypad.audio.PlaybackEngine,
    ) {
        val flowPre = engine.uiState.value
        val tAdv = SystemClock.elapsedRealtime()
        val pair = try {
            rule.runWithoutImplicitWait {
                // The test's frame clock is virtual (TestMonotonicFrameClock): the
                // recomposer only applies uiState writes when a frame is delivered.
                // Advance one frame so the tree reflects the samples' instant;
                // without this the semantics stay frozen at the last wait.
                rule.mainClock.advanceTimeByFrame()
                val node = rule.onNodeWithTag(TILE_TAG, useUnmergedTree = true).fetchSemanticsNode()
                node.config.get(TileSemantics.PlaybackStateKey) to
                    (node.config.get(TileSemantics.ProgressArcDegKey) ?: -1f)
            }
        } catch (_: AssertionError) {
            null
        }
        val tFetch = SystemClock.elapsedRealtime()
        samples.add(
            Sample(pair?.first, pair?.second ?: -1f, engine.uiState.value, tAdv, tFetch - tAdv, flowPre),
        )
    }

    // --- analysis ----------------------------------------------------------

    private fun analyze(recs: List<Sample>, fadeMs: Int): Map<String, Any> {
        val flowStates = recs.map { it.flow.state.name }
        val cycleOk = hasSubsequence(flowStates, CYCLE)
        var mismatches = 0
        var exact = 0
        val detail = StringBuilder()
        for (i in recs.indices) {
            val ui = recs[i].ui
            val lo = maxOf(0, i - WINDOW)
            val window = (lo..i).map { recs[it].flow.state.name }.toSet()
            when {
                ui == null -> {
                    mismatches++
                    if (detail.length < 200) detail.append("[$i] ui=null; ")
                }
                ui in window -> if (ui == recs[i].flow.state.name) exact++
                else -> {
                    mismatches++
                    if (detail.length < 200) {
                        detail.append("[$i] ui=$ui flow=${recs[i].flow.state.name} win=$window; ")
                    }
                }
            }
        }
        val last = recs.lastOrNull()
        val settleOk = last != null && last.ui == PlaybackState.IDLE.name &&
            last.flow.state == PlaybackState.IDLE
        // T-P6-2: arc angle vs position/length during PLAYING. A sample is only
        // comparable when the engine did NOT update inside the sample window: the
        // semantics tree is composed at the sample's advanceTimeByFrame, before
        // any engine write that lands after it, and on this device ExoPlayer's
        // position resamples in ~250 ms bursts under instrumentation (phase stays
        // smooth, so uiTick is not the burst source). A burst inside the window
        // makes the tree legitimately one engine-burst behind the live flow —
        // composition lag, not divergence — so such samples are excluded and
        // counted in arc_excluded instead.
        var arcN = 0
        var arcExcluded = 0
        var arcMax = 0.0
        var arcSum = 0.0
        val arcDetail = StringBuilder()
        for (i in recs.indices) {
            val r = recs[i]
            if (r.flow.state == PlaybackState.PLAYING && r.ui == PlaybackState.PLAYING.name) {
                val pre = r.flowPre
                if (pre == null || pre.progress != r.flow.progress) {
                    arcExcluded++
                    continue
                }
                val expected = r.flow.progress.toDouble() * Tunables.orientationFullDeg
                val delta = Math.abs(r.uiArc.toDouble() - expected)
                arcN++
                arcMax = maxOf(arcMax, delta)
                arcSum += delta
                if (arcDetail.length < 3000) {
                    arcDetail.append(
                        "[$i] ui=${r.uiArc} exp=${Math.round(expected * 100) / 100.0} " +
                            "d=${Math.round(delta * 100) / 100.0} adv=${r.tFetchMs} " +
                            "ph=${Math.round(r.flow.phase * 1000) / 1000.0} " +
                            "t=${r.tAdvMs % 100000}; ",
                    )
                }
            }
        }
        return mapOf(
            "samples" to recs.size,
            "mismatches" to mismatches,
            "exact_matches" to exact,
            "cycle_ok" to cycleOk,
            "settle_ok" to settleOk,
            "arc_n" to arcN,
            "arc_excluded" to arcExcluded,
            "arc_max_delta_deg" to Math.round(arcMax * 1000.0) / 1000.0,
            "arc_avg_delta_deg" to (if (arcN > 0) Math.round(arcSum / arcN * 1000.0) / 1000.0 else 0.0),
            "arc_detail" to arcDetail.toString(),
            "mismatch_detail" to detail.toString(),
            "poll_ms" to POLL_MS,
            "fade_ms" to fadeMs,
        )
    }

    private fun hasSubsequence(states: List<String>, target: List<String>): Boolean {
        var j = 0
        for (s in states) {
            if (j < target.size && s == target[j]) j++
        }
        return j == target.size
    }

    private fun emit(rec: Map<String, Any>) {
        val json = rec.entries.joinToString(",", "{", "}") { (k, v) ->
            val vs = if (v is String) "\"${v.replace("\"", "\\\"")}\"" else v.toString()
            "\"$k\":$vs"
        }
        File(ctx.filesDir, "p6_sync.json").writeText(json)
        Log.i(TAG, "p6 result: $json")
    }

    /** content:// SAF URI to the asset WAV, served by the app's FileProvider (as P4). */
    private fun safUri(): String {
        val dir = File(ctx.cacheDir, "camera").apply { mkdirs() }
        val f = File(dir, "ladder_test.wav")
        if (!f.exists()) {
            ctx.assets.open("ladder_test.wav").use { ins -> f.outputStream().use { ins.copyTo(it) } }
        }
        val authority = ctx.packageName + ".fileprovider"
        val uri = FileProvider.getUriForFile(ctx, authority, f)
        ctx.grantUriPermission(ctx.packageName, uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        return uri.toString()
    }

    companion object {
        private const val TAG = "PP_P6"
        private const val TILE_TAG = "tile_1"
        private const val POLL_MS = 16L
        private const val MIN_SAMPLES = 200
        private const val MIN_ARC_SAMPLES = 20
        private const val WINDOW = 2 // samples of allowed composition lag (i, i-1, i-2)
        private const val IDLE_BASELINE_MS = 300L
        private const val PLAY_HOLD_MS = 2_500L
        private const val SETTLE_MS = 400L
        private const val SETTLE_MAX_MS = 5_000L
        private const val SETTLE_FINAL_SAMPLES = 8
        private const val MAX_CYCLE_MS = 20_000L
        private val CYCLE = listOf("IDLE", "STARTING", "PLAYING", "FADING", "IDLE")
    }
}