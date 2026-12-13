package io.github.alexolvin.partypad

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.test.core.app.ApplicationProvider
import io.github.alexolvin.partypad.audio.PcmDecoder
import io.github.alexolvin.partypad.audio.PlaybackEngine
import io.github.alexolvin.partypad.audio.PlaybackEventObserver
import io.github.alexolvin.partypad.audio.PlaybackEventObserverProvider
import io.github.alexolvin.partypad.audio.RenderersFactoryProvider
import io.github.alexolvin.partypad.debug.DebugRenderersFactory
import io.github.alexolvin.partypad.domain.Tile
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Collections
import java.util.concurrent.CountDownLatch
import kotlin.math.log10
import kotlin.math.sqrt

/**
 * UX3 §1.6 per-tile parameter checks (T-TP-1..4, T-TP-6) and the seed-based
 * T-P4-6 latency rework. Clip bounds and the tile parameters are seeded into
 * the test DB through [P2Setup.setTile] (the §0.2 mechanism: parameters travel
 * through the repository, never through editor gestures), and each cycle runs
 * a headless [PlaybackEngine] exactly like P4ClipSweepTest /
 * PlayIsolationLadderTest (no activity launch — MIUI BAL).
 *
 * Wall-clock timings come from a recording [PlaybackEventObserver] and the
 * Tee WAV capture (DebugRenderersFactory, files/pcm/capture-N-0000.wav,
 * found by new-file enumeration); the raw numbers are written to
 * `filesDir/<name>_result.json` and the §1.6 thresholds are compared
 * host-side (tools/wp1), as in P4/P5.
 *
 *   tTp1  D ∈ {0, 500, 2000, 5000} x5: re-tap after 3 s -> per-tile fade-out
 *   tTp2  A ∈ {500, 1000} x5: fade-in ramp duration
 *   tTp3  A=1000, D=2000, re-tap 500 ms into the ramp: shortened fade
 *   tTp4  F9 (metro.wav) gain -6.0/0/+6.0 dB: byte-identity at 0, RMS delta
 *   tTp6  10 s clip, D ∈ {0, 2000}, A=0: clip-end fade by position + silence
 *   tP46  tap -> playout latency x30 (A = 0, seeded; p95 judged host-side)
 */
class PerTileFadeTest {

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

    // ---- observer recorder ----------------------------------------------------

    /** Records observer lines with monotonic wall-clock stamps, per cycle. */
    private class Recorder : PlaybackEventObserver {
        private val fadeStarts = Collections.synchronizedList(mutableListOf<LongArray>())
        private val fadeEnds = Collections.synchronizedList(mutableListOf<Long>())
        private val fadeInStarts = Collections.synchronizedList(mutableListOf<Long>())
        private val fadeInEnds = Collections.synchronizedList(mutableListOf<Long>())
        private val idleIds = Collections.synchronizedList(mutableListOf<String>())
        private val idleTimes = Collections.synchronizedList(mutableListOf<Long>())
        private val playouts = Collections.synchronizedList(mutableListOf<Long>())
        private val latencies = Collections.synchronizedList(mutableListOf<Long>())

        @Volatile
        var lastTapNs = 0L

        fun reset() {
            fadeStarts.clear(); fadeEnds.clear(); fadeInStarts.clear(); fadeInEnds.clear()
            idleIds.clear(); idleTimes.clear(); playouts.clear(); latencies.clear()
            lastTapNs = 0L
        }

        fun fadeStartList(): List<LongArray> = synchronized(fadeStarts) { ArrayList(fadeStarts) }
        fun fadeEndList(): List<Long> = synchronized(fadeEnds) { ArrayList(fadeEnds) }
        fun fadeInStartList(): List<Long> = synchronized(fadeInStarts) { ArrayList(fadeInStarts) }
        fun fadeInEndList(): List<Long> = synchronized(fadeInEnds) { ArrayList(fadeInEnds) }
        fun playoutList(): List<Long> = synchronized(playouts) { ArrayList(playouts) }
        fun latencyList(): List<Long> = synchronized(latencies) { ArrayList(latencies) }

        /** Wall-clock ms from [lastTapNs] to the first IDLE line of [tileId], or -1. */
        fun idleDelay(tileId: String): Long {
            val idx = synchronized(idleIds) { idleIds.indexOf(tileId) }
            if (idx < 0) return -1L
            return (idleTimes[idx] - lastTapNs) / 1_000_000
        }

        override fun onTap(tileId: String) {
            lastTapNs = SystemClock.elapsedRealtimeNanos()
        }

        override fun onState(tile: String, from: String, to: String) {
            if (to == "IDLE") {
                idleIds.add(tile)
                idleTimes.add(SystemClock.elapsedRealtimeNanos())
            }
        }

        override fun onPlayoutStart(tileId: String) {
            playouts.add(SystemClock.elapsedRealtimeNanos())
        }

        override fun onFadeStart(t0Ns: Long, dMs: Long) {
            fadeStarts.add(longArrayOf(t0Ns, dMs))
        }

        override fun onFadeEnd(tNs: Long) {
            fadeEnds.add(tNs)
        }

        override fun onFadeInStart(t0Ns: Long, aMs: Int) {
            fadeInStarts.add(t0Ns)
        }

        override fun onFadeInEnd(tNs: Long) {
            fadeInEnds.add(tNs)
        }

        override fun onLatency(tapNs: Long, playoutNs: Long) {
            latencies.add(playoutNs - tapNs)
        }

        override fun onLatencyDetail(
            tapNs: Long, prepareNs: Long, readyNs: Long, playoutNs: Long,
        ) {}

        override fun onPcmCapture(path: String) {}

        override fun onClipStart(tileId: String, startMs: Long?, endMs: Long?) {}
    }

    private val rec = Recorder()

    // ---- fixtures / seeding ---------------------------------------------------

    private fun copyFixture(name: String): Uri {
        val dest = File(ctx.filesDir, "audio/$name")
        dest.parentFile?.mkdirs()
        ctx.assets.open("fixtures/$name").use { input ->
            dest.outputStream().use { output -> input.copyTo(output) }
        }
        return Uri.fromFile(dest)
    }

    /** Seed the tile row (the §0.2 DB path) and return it from the repository. */
    private fun seedTile(
        position: Int, uri: Uri, startMs: Long, endMs: Long,
        fadeInMs: Int, fadeOutMs: Int, gainDbX10: Int,
    ): Tile {
        P2Setup.setTile(position) {
            it.copy(
                audioUri = uri.toString(),
                startMs = startMs,
                endMs = endMs,
                fadeInMs = fadeInMs,
                fadeOutMs = fadeOutMs,
                gainDbX10 = gainDbX10,
            )
        }
        return runBlocking { P2Setup.container().tileRepository.loadAll() }
            .first { it.position == position }
    }

    private fun installHook() {
        PlaybackEventObserverProvider.observer = rec
        RenderersFactoryProvider.factoryFor = { c, g, eq -> DebugRenderersFactory(c, g, eq) }
    }

    private fun uninstallHook() {
        PlaybackEventObserverProvider.observer = Noop
        RenderersFactoryProvider.factoryFor = null
    }

    private fun writeResult(name: String, json: JSONObject) {
        File(ctx.filesDir, "${name}_result.json").writeText(json.toString(2))
        Log.i(TAG, "$name written: $json")
    }

    /**
     * Wait for the capture file created after [before] (the Tee sink opens it
     * at prepare()); null on timeout.
     */
    private fun awaitCapture(before: Set<String>, timeoutMs: Long): File? {
        val dir = File(ctx.filesDir, "pcm")
        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        while (SystemClock.elapsedRealtime() < deadline) {
            val fresh = dir.listFiles { f -> f.isFile && f.name !in before }
                ?.sortedBy { it.name }
                ?.lastOrNull()
            if (fresh != null) return fresh
            Thread.sleep(50)
        }
        return null
    }

    private fun pcmFiles(): Set<String> =
        File(ctx.filesDir, "pcm").listFiles()?.map { it.name }?.toSet() ?: emptySet()

    /** The capture counter restarts per process, so stale capture-N files from
     *  an earlier instrument run would shadow the fresh capture (same name ->
     *  already in `before`, invisible to awaitCapture). Capture-based tests
     *  start from an empty pcm directory. */
    private fun clearPcm() {
        File(ctx.filesDir, "pcm").listFiles()?.forEach { it.delete() }
    }

    private fun waitIdle(tile: Tile, extraMs: Long): Long {
        val deadline = SystemClock.elapsedRealtime() + extraMs
        var idle = -1L
        while (SystemClock.elapsedRealtime() < deadline && idle < 0) {
            Thread.sleep(20)
            idle = rec.idleDelay(tile.id)
        }
        if (idle >= 0) Thread.sleep(300) // let the sink close and the WAV settle
        return idle
    }

    // ---- T-TP-1: per-tile fade-out --------------------------------------------

    @Test
    fun tTp1_perTileFadeOut() {
        installHook()
        val uri = copyFixture("metro.wav")
        val out = JSONArray()
        try {
            for ((pos, d) in D_VALUES.withIndex()) {
                for (run in 1..RUNS5) {
                    rec.reset()
                    val tile = seedTile(pos, uri, 0, CLIP_MS, 0, d, 0)
                    val engine = PlaybackEngine(ctx)
                    onMain { engine.onTileTap(tile) }
                    Thread.sleep(HOLD_MS)
                    onMain { engine.onTileTap(tile) }
                    val idle = waitIdle(tile, d + 4000L)
                    val fs = rec.fadeStartList()
                    val fe = rec.fadeEndList()
                    out.put(
                        JSONObject()
                            .put("d_ms", d)
                            .put("run", run)
                            .put("fade_starts", fs.size)
                            .put("fade_param_ms", if (fs.isEmpty()) -1 else fs.last()[1])
                            .put("fade_dur_ms", durMs(fs, fe))
                            .put("idle_delay_ms", idle),
                    )
                    onMain { engine.release() }
                    Thread.sleep(100)
                }
            }
        } finally {
            uninstallHook()
        }
        writeResult("tp1", JSONObject().put("cycles", out))
    }

    private fun durMs(fs: List<LongArray>, fe: List<Long>): Double =
        if (fs.isEmpty() || fe.isEmpty()) -1.0 else (fe.last() - fs.last()[0]) / 1_000_000.0

    // ---- T-TP-2: fade-in ramp ---------------------------------------------------

    @Test
    fun tTp2_fadeInRamp() {
        installHook()
        val uri = copyFixture("metro.wav")
        val out = JSONArray()
        try {
            for ((pos, a) in A_VALUES.withIndex()) {
                for (run in 1..RUNS5) {
                    rec.reset()
                    val tile = seedTile(pos, uri, 0, CLIP_MS, a, 0, 0)
                    val engine = PlaybackEngine(ctx)
                    onMain { engine.onTileTap(tile) }
                    val deadline = SystemClock.elapsedRealtime() + a + 3000
                    var seen = 0
                    while (SystemClock.elapsedRealtime() < deadline && seen == 0) {
                        Thread.sleep(20)
                        seen = rec.fadeInEndList().size
                    }
                    val t0 = rec.fadeInStartList().firstOrNull() ?: -1L
                    val t1 = rec.fadeInEndList().firstOrNull() ?: -1L
                    out.put(
                        JSONObject()
                            .put("a_ms", a)
                            .put("run", run)
                            .put(
                                "fade_in_dur_ms",
                                if (t0 < 0 || t1 < 0) -1.0 else (t1 - t0) / 1_000_000.0,
                            ),
                    )
                    onMain { engine.release() }
                    Thread.sleep(100)
                }
            }
        } finally {
            uninstallHook()
        }
        writeResult("tp2", JSONObject().put("cycles", out))
    }

    // ---- T-TP-3: re-tap during the ramp -----------------------------------------

    @Test
    fun tTp3_retapDuringRamp() {
        installHook()
        val uri = copyFixture("metro.wav")
        val out = JSONArray()
        try {
            for (run in 1..3) {
                rec.reset()
                val tile = seedTile(0, uri, 0, CLIP_MS, 1000, 2000, 0)
                val engine = PlaybackEngine(ctx)
                onMain { engine.onTileTap(tile) }
                val deadlineRamp = SystemClock.elapsedRealtime() + 3000
                while (SystemClock.elapsedRealtime() < deadlineRamp &&
                    rec.fadeInStartList().isEmpty()
                ) {
                    Thread.sleep(10)
                }
                val tRamp = rec.fadeInStartList().firstOrNull() ?: -1L
                // Re-tap 500 ms into the 1000 ms ramp.
                while (SystemClock.elapsedRealtimeNanos() < tRamp + 500_000_000L) {
                    Thread.sleep(10)
                }
                onMain { engine.onTileTap(tile) }
                val tap2 = rec.lastTapNs
                val deadlineFade = SystemClock.elapsedRealtime() + 3000
                while (SystemClock.elapsedRealtime() < deadlineFade &&
                    rec.fadeStartList().isEmpty()
                ) {
                    Thread.sleep(10)
                }
                // The retap fade-out lasts ~D·e/A ms (≈1 s here); recording
                // before it ends would race the FadeController completion.
                val deadlineEnd = SystemClock.elapsedRealtime() + 3000
                while (SystemClock.elapsedRealtime() < deadlineEnd &&
                    rec.fadeEndList().isEmpty()
                ) {
                    Thread.sleep(10)
                }
                val fs = rec.fadeStartList()
                val fe = rec.fadeEndList()
                out.put(
                    JSONObject()
                        .put("run", run)
                        .put(
                            "ramp_elapsed_ms",
                            if (tRamp < 0) -1.0 else (tap2 - tRamp) / 1_000_000.0,
                        )
                        .put("fade_param_ms", if (fs.isEmpty()) -1 else fs.last()[1])
                        .put("fade_dur_ms", durMs(fs, fe)),
                )
                onMain { engine.release() }
                Thread.sleep(100)
            }
        } finally {
            uninstallHook()
        }
        writeResult("tp3", JSONObject().put("cycles", out))
    }

    // ---- T-TP-4: gain trim --------------------------------------------------------

    @Test
    fun tTp4_gainTrim() {
        installHook()
        clearPcm()
        val uri = copyFixture("metro.wav")
        val ref = mutableListOf<Short>()
        val decoded = PcmDecoder(ctx).decode(
            uri, 0, CLIP_GAIN_MS,
            // The reference keeps the FIRST channel only: the decoder emits
            // interleaved stereo (metro.wav is dual-mono), while readWav below
            // reads the capture mono (channel 0) — comparing frame-for-frame.
            PcmDecoder.Consumer { s, _, ch ->
                var i = 0
                while (i < s.size) {
                    ref.add(s[i])
                    i += ch
                }
            },
        )
        val caps = mutableMapOf<Int, File>()
        try {
            for (g in GAIN_VALUES) {
                rec.reset()
                val before = pcmFiles()
                val tile = seedTile(0, uri, 0, CLIP_GAIN_MS, 0, 0, g)
                val engine = PlaybackEngine(ctx)
                onMain { engine.onTileTap(tile) }
                waitIdle(tile, CLIP_GAIN_MS + 5000)
                caps[g] = awaitCapture(before, 3000) ?: error("no capture for gain=$g")
                onMain { engine.release() }
                Thread.sleep(100)
            }
        } finally {
            uninstallHook()
        }
        val cap0 = readWav(caps[0]!!)
        val capP = readWav(caps[60]!!)
        val capM = readWav(caps[-60]!!)
        var mismatch = 0
        var compared = 0
        val n = minOf(cap0.size, ref.size)
        for (i in 0 until n) {
            compared++
            if (Math.round(cap0[i] * 32768.0).toInt() != ref[i].toInt()) mismatch++
        }
        writeResult(
            "tp4",
            JSONObject()
                .put("decoded_ok", decoded.ok)
                .put("ref_samples", ref.size)
                .put("cap0_samples", cap0.size)
                .put("compared", compared)
                .put("mismatch_at_0db", mismatch)
                .put("rms_delta_plus60_db", rmsDb(capP) - rmsDb(cap0))
                .put("rms_delta_minus60_db", rmsDb(capM) - rmsDb(cap0)),
        )
    }

    // ---- T-TP-6: fade at the clip end ----------------------------------------------

    @Test
    fun tTp6_clipEndFade() {
        installHook()
        clearPcm()
        val uri = copyFixture("metro.wav")
        val out = JSONArray()
        try {
            for ((pos, d) in listOf(0 to 0, 1 to 2000)) {
                rec.reset()
                val before = pcmFiles()
                val tile = seedTile(pos, uri, 0, CLIP_MS, 0, d, 0)
                val engine = PlaybackEngine(ctx)
                // Player-position samples: uiState is resampled every 16 ms
                // from player.currentPosition. The clip-end criterion is «по
                // позиции» — wall clock from playout-start does not agree with
                // the platform session clock (priming / output buffer), so the
                // position at each fade event is reconstructed by interpolating
                // this stream instead.
                val samples = Collections.synchronizedList(mutableListOf<LongArray>())
                val stop = java.util.concurrent.atomic.AtomicBoolean(false)
                val sampler = Thread {
                    var last = -1f
                    while (!stop.get()) {
                        val s = engine.uiState.value
                        if (s.tileId != null && s.progress != last) {
                            last = s.progress
                            samples.add(
                                longArrayOf(
                                    SystemClock.elapsedRealtimeNanos(),
                                    (s.progress * CLIP_MS).toLong(),
                                ),
                            )
                        }
                        Thread.sleep(4)
                    }
                }
                sampler.start()
                onMain { engine.onTileTap(tile) }
                waitIdle(tile, CLIP_MS + 6000)
                stop.set(true)
                sampler.join(1000)
                val f = awaitCapture(before, 3000) ?: error("no capture for d=$d")
                val wav = readWav(f)
                val rate = wavRate(f)
                val fs = rec.fadeStartList()
                val fe = rec.fadeEndList()
                val play = rec.playoutList().firstOrNull() ?: -1L
                val posJson = JSONArray()
                synchronized(samples) {
                    for (smp in samples) {
                        posJson.put(JSONArray().put(smp[0]).put(smp[1]))
                    }
                }
                out.put(
                    JSONObject()
                        .put("d_ms", d)
                        .put("fade_starts", fs.size)
                        .put("fade_param_ms", if (fs.isEmpty()) -1 else fs.last()[1])
                        .put("fade_dur_ms", durMs(fs, fe))
                        .put("fade_start_ns", if (fs.isEmpty()) -1L else fs.last()[0])
                        .put("fade_end_ns", if (fe.isEmpty()) -1L else fe.last())
                        .put("pos_samples", posJson)
                        .put(
                            "fade_wall_ms",
                            if (fs.isEmpty() || play < 0) -1.0
                            else (fs.last()[0] - play) / 1_000_000.0,
                        )
                        .put("clip_dur_ms", wav.size * 1000.0 / rate)
                        .put("rms_tail50_dbfs", rmsWindow(wav, rate, 9.95, 1.0))
                        .put("rms_tail500_dbfs", rmsWindow(wav, rate, 9.5, 1.0))
                        .put("rms_mid_dbfs", rmsWindow(wav, rate, 2.0, 2.45)),
                )
                onMain { engine.release() }
                Thread.sleep(100)
            }
        } finally {
            uninstallHook()
        }
        writeResult("tp6", JSONObject().put("cycles", out))
    }

    // ---- T-P4-6 rework: seeded latency ------------------------------------------------

    @Test
    fun tP46_latencySeeded() {
        installHook()
        val uri = copyFixture("metro.wav")
        val lat = JSONArray()
        try {
            val tile = seedTile(0, uri, 0, CLIP_MS, 0, 0, 0)
            for (run in 1..LATENCY_RUNS) {
                rec.reset()
                val engine = PlaybackEngine(ctx)
                onMain { engine.onTileTap(tile) }
                val deadline = SystemClock.elapsedRealtime() + 3000
                while (SystemClock.elapsedRealtime() < deadline &&
                    rec.playoutList().isEmpty()
                ) {
                    Thread.sleep(10)
                }
                lat.put(rec.latencyList().lastOrNull() ?: -1L)
                onMain { engine.onTileLongTap(tile) }
                waitIdle(tile, 2000)
                onMain { engine.release() }
                Thread.sleep(50)
            }
        } finally {
            uninstallHook()
        }
        writeResult("p46", JSONObject().put("latencies_ns", lat))
    }

    // ---- WAV helpers -------------------------------------------------------------------

    private fun readWav(f: File): DoubleArray {
        val b = f.readBytes()
        var i = 12
        var channels = 1
        var bits = 16
        var code = 1
        var dataOff = -1
        var dataLen = 0
        while (i + 8 <= b.size) {
            val id = String(b, i, 4)
            val sz = le32(b, i + 4)
            if (id == "fmt ") {
                channels = le16(b, i + 10)
                code = le16(b, i + 20)
                bits = le16(b, i + 22)
            }
            if (id == "data") {
                dataOff = i + 8
                dataLen = sz
            }
            i += 8 + sz + (sz and 1)
        }
        require(dataOff > 0) { "no data chunk in ${f.name}" }
        val bytes = minOf(dataLen, b.size - dataOff)
        val frames = bytes / (bits / 8 * channels)
        val out = DoubleArray(frames)
        for (n in 0 until frames) {
            val off = dataOff + n * (bits / 8) * channels // first channel only
            out[n] = when {
                bits == 16 -> le16s(b, off) / 32768.0
                bits == 32 && code == 3 -> Float.fromBits(le32(b, off)).toDouble()
                else -> error("unsupported wav format bits=$bits code=$code")
            }
        }
        return out
    }

    private fun wavRate(f: File): Int {
        val b = f.readBytes()
        var i = 12
        while (i + 8 <= b.size) {
            val id = String(b, i, 4)
            val sz = le32(b, i + 4)
            if (id == "fmt ") return le32(b, i + 12)
            i += 8 + sz + (sz and 1)
        }
        error("no fmt chunk")
    }

    private fun rmsDb(x: DoubleArray): Double = rmsRange(x, 0, x.size)

    private fun rmsRange(x: DoubleArray, from: Int, to: Int): Double {
        val hi = minOf(to, x.size)
        val n = maxOf(1, hi - from)
        var sum = 0.0
        for (i in from until hi) sum += x[i] * x[i]
        val rms = sqrt(sum / n)
        return if (rms <= 0.0) -200.0 else 20.0 * log10(rms)
    }

    private fun rmsWindow(x: DoubleArray, rate: Int, fromSec: Double, toSec: Double): Double =
        rmsRange(x, (fromSec * rate).toInt(), (toSec * rate).toInt())

    private fun le16(b: ByteArray, off: Int): Int =
        (b[off].toInt() and 0xFF) or ((b[off + 1].toInt() and 0xFF) shl 8)

    private fun le16s(b: ByteArray, off: Int): Short = le16(b, off).toShort()

    private fun le32(b: ByteArray, off: Int): Int =
        (b[off].toInt() and 0xFF) or ((b[off + 1].toInt() and 0xFF) shl 8) or
            ((b[off + 2].toInt() and 0xFF) shl 16) or ((b[off + 3].toInt() and 0xFF) shl 24)

    // ---- STOP_THIS on the FADING tile (3.2 regression) -----------------------

    /**
     * 3.2 regression (the engine STOP_THIS fix) + DS3 §2.1: a tile that reached
     * FADING still owns the fading slot. Cycle: A plays -> short tap B (A goes
     * to FADING, B becomes active) -> long tap A while A is still mid-fade.
     * DS3 §2.1 made LONG_TAP open the editor in every state and stop nothing:
     * A's fade tail keeps running and A reaches IDLE only when the fade
     * completes (FADE_COMPLETED), while B keeps playing throughout. Before the
     * engine fix the ACTIVE tile (B) was stopped and A's fade ran out over
     * silence; with the old LONG_TAP-stops row A would go IDLE immediately.
     *
     * Hard gate: A is NOT stopped early by the long-press, A reaches IDLE when
     * its fade completes AND the active player survives and keeps playing.
     * The numbers are also written to filesDir/tp7_result.json as evidence.
     */
    @Test
    fun tTp7_stopFadingTileKeepsActive() {
        installHook()
        val uri = copyFixture("metro.wav")
        try {
            rec.reset()
            val fadeD = 5000 // A fades slowly, so it is still FADING at the long tap
            val a = seedTile(0, uri, 0, CLIP_MS, 0, fadeD, 0)
            val b = seedTile(1, uri, 0, CLIP_MS, 0, fadeD, 0)
            val engine = PlaybackEngine(ctx)
            onMain { engine.onTileTap(a) }     // A starts playing
            Thread.sleep(HOLD_MS)              // let A reach PLAYING
            onMain { engine.onTileTap(b) }     // A -> FADING (owns the fading slot), B -> active
            Thread.sleep(HOLD_MS)              // B starts; A is ~HOLD_MS into its 5 s fade
            onMain { engine.onTileLongTap(a) } // DS3 §2.1: OPEN_EDITOR; the fade tail continues
            Thread.sleep(1000)
            // DS3 §2.1: the long-press must not stop the fade — A is still
            // FADING a second in (its 5 s tail has barely run).
            val stoppedEarly = rec.idleDelay(a.id) >= 0
            val idleA = waitIdle(a, fadeD + 2000L) // IDLE arrives with FADE_COMPLETED
            var activeSurvives = false
            var activePlays = false
            onMain {
                val p = engine.activePlayer
                activeSurvives = p != null
                activePlays = p?.isPlaying == true
            }
            writeResult(
                "tp7",
                JSONObject()
                    .put("fade_d_ms", fadeD)
                    .put("idle_a_ms", idleA)
                    .put("active_survives", activeSurvives)
                    .put("active_playing", activePlays),
            )
            onMain { engine.release() }
            assertFalse("the long-press must not stop the fading tile's fade (DS3 §2.1)", stoppedEarly)
            assertTrue("A must reach IDLE when its fade completes", idleA >= 0)
            assertTrue("the active tile must survive the fading tile's long-press", activeSurvives)
            assertTrue("the active tile must keep playing", activePlays)
        } finally {
            uninstallHook()
        }
    }

    companion object {
        private const val TAG = "PP_TP"
        private const val RUNS5 = 5
        // criteria.yaml p4.latency_n_taps — T-P4-6 keeps the established sample count.
        private const val LATENCY_RUNS = 30
        private const val HOLD_MS = 3000L
        private const val CLIP_MS = 10000L
        private const val CLIP_GAIN_MS = 4000L
        private val D_VALUES = intArrayOf(0, 500, 2000, 5000)
        private val A_VALUES = intArrayOf(500, 1000)
        private val GAIN_VALUES = intArrayOf(-60, 0, 60)

        private val Noop = object : PlaybackEventObserver {
            override fun onTap(tileId: String) {}
            override fun onState(tile: String, from: String, to: String) {}
            override fun onPlayoutStart(tileId: String) {}
            override fun onFadeStart(t0Ns: Long, dMs: Long) {}
            override fun onFadeEnd(tNs: Long) {}
            override fun onFadeInStart(t0Ns: Long, aMs: Int) {}
            override fun onFadeInEnd(tNs: Long) {}
            override fun onLatency(tapNs: Long, playoutNs: Long) {}
            override fun onLatencyDetail(
                tapNs: Long, prepareNs: Long, readyNs: Long, playoutNs: Long,
            ) {}

            override fun onPcmCapture(path: String) {}
            override fun onClipStart(tileId: String, startMs: Long?, endMs: Long?) {}
        }
    }
}