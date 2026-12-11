package io.github.alexolvin.partypad

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.test.core.app.ApplicationProvider
import io.github.alexolvin.partypad.audio.PlaybackEngine
import io.github.alexolvin.partypad.audio.PlaybackEventObserver
import io.github.alexolvin.partypad.audio.PlaybackEventObserverProvider
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Test
import java.io.File
import java.util.Collections
import java.util.concurrent.CountDownLatch

/**
 * UX4 §4.3 measurement probe: 30 seeded taps recording the engine's full
 * latency breakdown (tap -> prepare -> ready -> playout) per run, written to
 * filesDir/p46probe_result.json for the host-side stage comparison against
 * the 23d893d4 base. Measurement-only mirror of tP46_latencySeeded with
 * [PlaybackEventObserver.onLatencyDetail] recorded instead of the total.
 */
class LatencyStageProbeTest {

    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private val mainHandler = Handler(Looper.getMainLooper())

    private fun onMain(block: () -> Unit) {
        val latch = CountDownLatch(1)
        mainHandler.post {
            try {
                block()
            } finally {
                latch.countDown()
            }
        }
        latch.await()
    }

    private class Recorder : PlaybackEventObserver {
        val details = Collections.synchronizedList(mutableListOf<LongArray>())
        val playouts = Collections.synchronizedList(mutableListOf<Long>())

        fun reset() {
            details.clear()
            playouts.clear()
        }

        override fun onTap(tileId: String) {}
        override fun onState(tile: String, from: String, to: String) {}
        override fun onPlayoutStart(tileId: String) {
            playouts.add(SystemClock.elapsedRealtimeNanos())
        }

        override fun onFadeStart(t0Ns: Long, dMs: Long) {}
        override fun onFadeEnd(tNs: Long) {}
        override fun onFadeInStart(t0Ns: Long, aMs: Int) {}
        override fun onFadeInEnd(tNs: Long) {}
        override fun onLatency(tapNs: Long, playoutNs: Long) {}
        override fun onLatencyDetail(
            tapNs: Long, prepareNs: Long, readyNs: Long, playoutNs: Long,
        ) {
            details.add(longArrayOf(tapNs, prepareNs, readyNs, playoutNs))
        }

        override fun onPcmCapture(path: String) {}
        override fun onClipStart(tileId: String, startMs: Long?, endMs: Long?) {}
    }

    private val rec = Recorder()

    @Test
    fun probeThirtyTaps() {
        val prev = PlaybackEventObserverProvider.observer
        PlaybackEventObserverProvider.observer = rec
        val dest = File(ctx.filesDir, "audio/metro.wav")
        dest.parentFile?.mkdirs()
        ctx.assets.open("fixtures/metro.wav").use { input ->
            dest.outputStream().use { output -> input.copyTo(output) }
        }
        val uri = Uri.fromFile(dest)
        P2Setup.setTile(0) {
            it.copy(
                audioUri = uri.toString(),
                startMs = 0,
                endMs = CLIP_MS,
                fadeInMs = 0,
                fadeOutMs = 0,
                gainDbX10 = 0,
            )
        }
        val tile = runBlocking { P2Setup.container().tileRepository.loadAll() }
            .first { it.position == 0 }
        val out = JSONArray()
        try {
            for (run in 1..RUNS) {
                rec.reset()
                val engine = PlaybackEngine(ctx)
                onMain { engine.onTileTap(tile) }
                val deadline = SystemClock.elapsedRealtime() + 3000
                while (SystemClock.elapsedRealtime() < deadline &&
                    rec.playouts.isEmpty()
                ) {
                    Thread.sleep(10)
                }
                val obj = JSONObject().put("run", run)
                val d = rec.details.lastOrNull()
                if (d != null) {
                    obj.put("tap_ns", d[0])
                        .put("prepare_ns", d[1])
                        .put("ready_ns", d[2])
                        .put("playout_ns", d[3])
                }
                out.put(obj)
                onMain { engine.onTileLongTap(tile) }
                Thread.sleep(300)
                onMain { engine.release() }
                Thread.sleep(100)
            }
        } finally {
            PlaybackEventObserverProvider.observer = prev
        }
        val json = JSONObject().put("details", out)
            .put("timestamp_ms", SystemClock.elapsedRealtime())
        File(ctx.filesDir, "p46probe_result.json").writeText(json.toString(2))
        Log.i(TAG, "probe written: ${out.length()} details")
    }

    companion object {
        private const val TAG = "PP_P46PROBE"
        private const val RUNS = 30
        private const val CLIP_MS = 10000L
    }
}