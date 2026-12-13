package io.github.alexolvin.partypad

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.media3.common.Player
import androidx.test.core.app.ApplicationProvider
import io.github.alexolvin.partypad.audio.PlaybackEngine
import io.github.alexolvin.partypad.audio.RenderersFactoryProvider
import io.github.alexolvin.partypad.debug.DebugRenderersFactory
import io.github.alexolvin.partypad.domain.Tile
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Test
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicBoolean

/**
 * P4 clip capture — instrumented tests that set clip bounds DIRECTLY on the PlaybackEngine
 * (no UI input), play each clip, and record the WAV capture index. Fixtures are bundled
 * in the app's assets (no runtime permissions needed). The e2e driver pulls the WAVs and
 * the result JSON, then analyzes duration / first-click / tone on the host.
 *
 * Test methods (each specifies its own fixture asset):
 *   sweep_F1 — FLAC 44.1k/16, 7 starts × 3 runs (frame model)
 *   sweep_F2 — FLAC 96k/24,  7 starts × 3 runs
 *   sweep_F4 — MP3 VBR,      7 starts × 3 runs
 *   sweep_F5 — MP3 CBR,      7 starts × 3 runs
 *   sweep_F6 — AAC-LC m4a,   7 starts × 3 runs
 *   sweep_F8 — Opus,         7 starts × 3 runs
 *   t4_1     — start=10500, 3 runs (T-P4-1: duration check)
 *   t4_2     — start=10500, 3 runs (T-P4-2: first click + tone)
 *   t4_3     — start=100000, 3 runs (T-P4-3: deep seek)
 *
 * Results: filesDir/p4_<name>_result.json
 * WAVs: filesDir/pcm/capture-N-0000.wav (N = sequential, 1-based per process)
 */
class P4ClipSweepTest {

    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private val mainHandler = Handler(Looper.getMainLooper())

    private fun onMain(block: () -> Unit) {
        val latch = CountDownLatch(1)
        mainHandler.post {
            try { block() } finally { latch.countDown() }
        }
        latch.await()
    }

    // Sweep: 7 starts × 3 runs per format
    private val SWEEP_STARTS = longArrayOf(10000, 10500, 10550, 10600, 10700, 10800, 11000)

    @Test fun sweep_F1() = runSweepAsset("metro_44k16.flac", SWEEP_STARTS, "sweep_F1")
    @Test fun sweep_F2() = runSweepAsset("metro_96k24.flac", SWEEP_STARTS, "sweep_F2")
    @Test fun sweep_F4() = runSweepAsset("metro_vbr.mp3",    SWEEP_STARTS, "sweep_F4")
    @Test fun sweep_F5() = runSweepAsset("metro_cbr.mp3",    SWEEP_STARTS, "sweep_F5")
    @Test fun sweep_F6() = runSweepAsset("metro.m4a",        SWEEP_STARTS, "sweep_F6")
    @Test fun sweep_F8() = runSweepAsset("metro.opus",       SWEEP_STARTS, "sweep_F8")

    // T-P4-1: per-format duration check (start=10500, 3 runs)
    @Test fun t4_1_F1() = runSweepAsset("metro_44k16.flac",       longArrayOf(10500), "t4_1_F1")
    @Test fun t4_1_F2() = runSweepAsset("metro_96k24.flac",       longArrayOf(10500), "t4_1_F2")
    @Test fun t4_1_F3() = runSweepAsset("metro_44k16_noseek.flac", longArrayOf(10500), "t4_1_F3")
    @Test fun t4_1_F4() = runSweepAsset("metro_vbr.mp3",          longArrayOf(10500), "t4_1_F4")
    @Test fun t4_1_F5() = runSweepAsset("metro_cbr.mp3",          longArrayOf(10500), "t4_1_F5")
    @Test fun t4_1_F6() = runSweepAsset("metro.m4a",              longArrayOf(10500), "t4_1_F6")
    @Test fun t4_1_F7() = runSweepAsset("metro.ogg",              longArrayOf(10500), "t4_1_F7")
    @Test fun t4_1_F8() = runSweepAsset("metro.opus",             longArrayOf(10500), "t4_1_F8")
    @Test fun t4_1_F9() = runSweepAsset("metro.wav",              longArrayOf(10500), "t4_1_F9")

    // T-P4-2: per-format first-click + tone (start=10500, 3 runs)
    @Test fun t4_2_F9() = runSweepAsset("metro.wav",              longArrayOf(10500), "t4_2_F9")
    @Test fun t4_2_F1() = runSweepAsset("metro_44k16.flac",       longArrayOf(10500), "t4_2_F1")

    // T-P4-3: deep-seek F3 (start=100000, 3 runs)
    @Test fun t4_3() = runSweepAsset("metro_44k16_noseek.flac", longArrayOf(100000), "t4_3")

    /** Copy an asset to filesDir and run the sweep against it. */
    private fun runSweepAsset(assetName: String, starts: LongArray, name: String) {
        val dest = File(ctx.filesDir, "audio/$assetName")
        dest.parentFile?.mkdirs()
        ctx.assets.open("fixtures/$assetName").use { input ->
            dest.outputStream().use { output -> input.copyTo(output) }
        }
        val uri = Uri.fromFile(dest)
        Log.i(TAG, "$name: asset=$assetName size=${dest.length()} uri=$uri")

        val results = mutableListOf<Map<String, Any>>()
        var captureIdx = 0

        for (startMs in starts) {
            val endMs = startMs + CLIP_DUR_MS
            for (run in 1..RUNS) {
                captureIdx++
                val ok = playClip(uri, startMs, endMs)
                results.add(mapOf(
                    "start_ms" to startMs,
                    "end_ms" to endMs,
                    "run" to run,
                    "capture_idx" to captureIdx,
                    "playback_ok" to ok
                ))
                Log.i(TAG, "$name: start=$startMs run=$run ok=$ok capture=$captureIdx")
            }
        }

        writeResult(name, results, null)
    }

    /** Play one clip through the full PlaybackEngine; return true if it reached STATE_ENDED. */
    private fun playClip(uri: Uri, startMs: Long, endMs: Long): Boolean {
        RenderersFactoryProvider.factoryFor = { c, g, eq -> DebugRenderersFactory(c, g, eq) }
        val engine = PlaybackEngine(ctx)
        val tile = Tile(position = 0, audioUri = uri.toString(), startMs = startMs, endMs = endMs)
        onMain { engine.onTileTap(tile) }
        val ended = waitForEnd(engine)
        onMain { engine.release() }
        RenderersFactoryProvider.factoryFor = null
        return ended
    }

    /** Wait for the active player to reach STATE_ENDED (timeout 20 s). */
    private fun waitForEnd(engine: PlaybackEngine): Boolean {
        val reached = AtomicBoolean(false)
        val stop = AtomicBoolean(false)
        val ticker = object : Runnable {
            override fun run() {
                if (stop.get()) return
                val p = engine.activePlayer
                if (p != null && p.playbackState == Player.STATE_ENDED) {
                    reached.set(true); stop.set(true); return
                }
                mainHandler.postDelayed(this, 100)
            }
        }
        mainHandler.postDelayed(ticker, 100)
        val deadline = SystemClock.elapsedRealtime() + TIMEOUT_MS
        while (!reached.get() && SystemClock.elapsedRealtime() < deadline) {
            Thread.sleep(100)
        }
        stop.set(true)
        mainHandler.post { mainHandler.removeCallbacks(ticker) }
        return reached.get()
    }

    private fun writeResult(name: String, results: List<Map<String, Any>>, error: String?) {
        val json = JSONObject()
        val arr = JSONArray()
        for (r in results) {
            val obj = JSONObject()
            for ((k, v) in r) obj.put(k, v)
            arr.put(obj)
        }
        json.put("clips", arr)
        json.put("timestamp_ms", SystemClock.elapsedRealtime())
        if (error != null) json.put("error", error)
        File(ctx.filesDir, "p4_${name}_result.json").writeText(json.toString(2))
        Log.i(TAG, "$name: result written, clips=${results.size}")
    }

    companion object {
        private const val TAG = "PP_SWEEP"
        private const val RUNS = 3
        private const val CLIP_DUR_MS = 10000L
        private const val TIMEOUT_MS = 20000L
    }
}
