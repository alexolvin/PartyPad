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
import io.github.alexolvin.partypad.audio.PlaybackEventObserver
import io.github.alexolvin.partypad.audio.PlaybackEventObserverProvider
import io.github.alexolvin.partypad.audio.RenderersFactoryProvider
import io.github.alexolvin.partypad.debug.DebugRenderersFactory
import io.github.alexolvin.partypad.domain.Tile
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Test
import java.io.File
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicBoolean

/**
 * U2-5 / U2-7 / U2-8 (TZ addendum UX1): the editor preview is a real clip in
 * the same engine pool (PREVIEW_TILE_ID), so:
 *  - U2-5: `startPreview` of [10.5, 20.5] for F1/F9 captures a WAV that must
 *    match the host reference decode of the same range (T-P4-1/2 tolerances,
 *    compared on the host by the e2e driver);
 *  - U2-7: starting the preview at 15.0 s (the playhead position) captures a
 *    WAV whose first click sits at 0.0 s from 15.0 (format tolerance);
 *  - U2-8: with a tile playing, starting a preview fades the tile (PP_EVT
 *    PLAYING->FADING) before the preview reaches PLAYING.
 * WAV capture goes through [DebugRenderersFactory] exactly like P4ClipSweepTest.
 */
class U2PreviewTest {

    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private val mainHandler = Handler(Looper.getMainLooper())

    private fun onMain(block: () -> Unit) {
        val latch = CountDownLatch(1)
        mainHandler.post {
            try { block() } finally { latch.countDown() }
        }
        latch.await()
    }

    /** Copy an asset to filesDir/audio/ and return its file URI. */
    private fun assetUri(assetName: String): String {
        val dest = File(ctx.filesDir, "audio/$assetName")
        dest.parentFile?.mkdirs()
        if (!dest.exists() || dest.length() == 0L) {
            ctx.assets.open("fixtures/$assetName").use { i ->
                dest.outputStream().use { o -> i.copyTo(o) }
            }
        }
        return Uri.fromFile(dest).toString()
    }

    private fun previewTile(uri: String, startMs: Long, endMs: Long): Tile = Tile(
        id = PlaybackEngine.PREVIEW_TILE_ID,
        position = 0,
        name = "U2-preview",
        audioUri = uri,
        audioDurationMs = 120000L,
        startMs = startMs,
        endMs = endMs,
    )

    /** Play the preview clip; return the WAV path the capture sink wrote, or null. */
    private fun capturePreview(uri: String, startMs: Long, endMs: Long): String? {
        val pcmDir = File(ctx.filesDir, "pcm")
        val before = pcmDir.listFiles()?.map { it.name }?.toSet() ?: emptySet()
        // The sink writes capture-<n>-0000.wav with n = DebugRenderersFactory's
        // per-process counter (P4 convention). A directory diff breaks on reruns:
        // filesDir persists on the device and the counter restarts at 1, so the
        // fresh capture overwrites a leftover and looks "not fresh".
        val idx = ++captureIdx
        RenderersFactoryProvider.factoryFor = { c, g, eq -> DebugRenderersFactory(c, g, eq) }
        val engine = PlaybackEngine(ctx)
        onMain { engine.startPreview(previewTile(uri, startMs, endMs)) }
        val ended = waitForEnd(engine)
        onMain { engine.release() }
        RenderersFactoryProvider.factoryFor = null
        Log.i(TAG, "capturePreview: idx=$idx ended=$ended")
        val named = pcmDir.listFiles()?.filter { it.name.startsWith("capture-$idx-") }
            ?.maxByOrNull { it.lastModified() }
        if (named != null && named.length() > 0L) return named.absolutePath
        val fresh = pcmDir.listFiles()?.map { it.name }?.toSet() ?: emptySet()
        val added = (fresh - before).firstOrNull() ?: return null
        return File(pcmDir, added).absolutePath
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

    // --- U2-5: preview == tile clip, F1 + F9 ---------------------------------

    @Test
    fun u2_5() {
        val rows = JSONArray()
        for ((fmt, asset) in listOf("F1" to "metro_44k16.flac", "F9" to "metro.wav")) {
            val uri = assetUri(asset)
            val wav = capturePreview(uri, CLIP_START_MS, CLIP_END_MS)
            Log.i(TAG, "u2_5: fmt=$fmt wav=$wav")
            rows.put(JSONObject()
                .put("fmt", fmt)
                .put("asset", asset)
                .put("clip_start_ms", CLIP_START_MS)
                .put("clip_end_ms", CLIP_END_MS)
                .put("wav", if (wav != null) File(wav).name else JSONObject.NULL))
        }
        File(ctx.filesDir, "u2_5.json").writeText(
            JSONObject().put("clips", rows).toString(2),
        )
    }

    // --- U2-7: Play from the playhead at 15.0 s -------------------------------

    @Test
    fun u2_7() {
        val uri = assetUri("metro_44k16.flac")
        val wav = capturePreview(uri, PLAYHEAD_MS, CLIP_END_MS)
        Log.i(TAG, "u2_7: wav=$wav")
        File(ctx.filesDir, "u2_7.json").writeText(
            JSONObject()
                .put("asset", "metro_44k16.flac")
                .put("clip_start_ms", PLAYHEAD_MS)
                .put("clip_end_ms", CLIP_END_MS)
                .put("wav", if (wav != null) File(wav).name else JSONObject.NULL)
                .toString(2),
        )
    }

    // --- U2-8: tile playing -> preview steals with a fade ---------------------

    @Test
    fun u2_8() {
        val recorder = RecordingObserver()
        val previous = PlaybackEventObserverProvider.observer
        PlaybackEventObserverProvider.observer = recorder
        val engine = PlaybackEngine(ctx)
        val uri = assetUri("metro_44k16.flac")
        val tile = Tile(position = 0, name = "U2-8-tile", audioUri = uri,
            audioDurationMs = 120000L, startMs = 0L, endMs = 30000L)
        try {
            onMain { engine.onTileTap(tile) }
            val playout = awaitEvent(recorder, tile.id, "PLAYING", 8000)
            onMain { engine.startPreview(previewTile(uri, CLIP_START_MS, CLIP_END_MS)) }
            val previewPlaying =
                awaitEvent(recorder, PlaybackEngine.PREVIEW_TILE_ID, "PLAYING", 8000)
            val faded = recorder.events().any {
                it.first == tile.id && it.second == "PLAYING" && it.third == "FADING"
            }
            val fadeBeforePreview = faded && previewPlaying &&
                recorder.indexOfFade(tile.id) in 0 until recorder.indexOfPreviewPlaying()
            Log.i(TAG, "u2_8: playout=$playout previewPlaying=$previewPlaying faded=$faded")
            File(ctx.filesDir, "u2_8.json").writeText(
                JSONObject()
                    .put("tile_playout_started", playout)
                    .put("preview_reached_playing", previewPlaying)
                    .put("tile_faded", faded)
                    .put("fade_before_preview_playing", fadeBeforePreview)
                    .put("events", JSONArray(recorder.eventsJson()))
                    .toString(2),
            )
        } finally {
            onMain { engine.release() }
            PlaybackEventObserverProvider.observer = previous
        }
    }

    private fun awaitEvent(
        recorder: RecordingObserver,
        tileId: String,
        toState: String,
        timeoutMs: Long,
    ): Boolean {
        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        while (SystemClock.elapsedRealtime() < deadline) {
            if (recorder.events().any { it.first == tileId && it.third == toState }) return true
            Thread.sleep(50)
        }
        return false
    }

    /** Collects onState lines as (tile, from, to) triples for the U2-8 check. */
    private class RecordingObserver : PlaybackEventObserver {
        private val events = Collections.synchronizedList(mutableListOf<Triple<String, String, String>>())

        fun events(): List<Triple<String, String, String>> = synchronized(events) { ArrayList(events) }

        fun indexOfFade(tileId: String): Int =
            events().indexOfFirst { it.first == tileId && it.third == "FADING" }

        fun indexOfPreviewPlaying(): Int =
            events().indexOfFirst {
                it.first == PlaybackEngine.PREVIEW_TILE_ID && it.third == "PLAYING"
            }

        fun eventsJson(): List<JSONObject> = events().map { (t, f, to) ->
            JSONObject().put("tile", t).put("from", f).put("to", to)
        }

        override fun onTap(tileId: String) {}
        override fun onState(tile: String, from: String, to: String) {
            events.add(Triple(tile, from, to))
        }
        override fun onPlayoutStart(tileId: String) {}
        override fun onFadeStart(t0Ns: Long, dMs: Long) {}
        override fun onFadeEnd(tNs: Long) {}
        override fun onLatency(tapNs: Long, playoutNs: Long) {}
        override fun onLatencyDetail(
            tapNs: Long, prepareNs: Long, readyNs: Long, playoutNs: Long,
        ) {}
        override fun onPcmCapture(path: String) {}
        override fun onClipStart(tileId: String, startMs: Long?, endMs: Long?) {}
        override fun onFadeInStart(t0Ns: Long, aMs: Int) {}
        override fun onFadeInEnd(tNs: Long) {}
    }

    companion object {
        private const val TAG = "PP_U2_PREVIEW"
        private const val CLIP_START_MS = 10500L
        private const val CLIP_END_MS = 20500L
        private const val PLAYHEAD_MS = 15000L
        private const val TIMEOUT_MS = 20000L
        // Per-process counter mirroring DebugRenderersFactory's capture counter
        // (the sink names files capture-<n>-0000.wav, n = its incrementAndGet()).
        private var captureIdx = 0
    }
}