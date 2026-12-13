package io.github.alexolvin.partypad

import android.content.Context
import android.content.Intent
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.core.content.FileProvider
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import io.github.alexolvin.partypad.audio.PlaybackEngine
import io.github.alexolvin.partypad.audio.PlayerFactory
import io.github.alexolvin.partypad.audio.RenderersFactoryProvider
import io.github.alexolvin.partypad.debug.DebugRenderersFactory
import io.github.alexolvin.partypad.domain.Tile
import org.junit.Test
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Step 3 — isolation ladder for the no-playout defect (STARTING -> never PLAYING, Step 2 verdict:
 * the player reaches onAudioSessionIdChanged but never reaches READY / isPlaying, no error).
 *
 * Five SEPARATE instrumented tests. Each plays a 10 s clip through progressively more of the
 * production audio stack, [RUNS] consecutive in-process attempts (a fresh player per attempt, fully
 * released between), and records the fraction reaching `isPlaying=true AND currentPosition>500 ms`
 * within [TIMEOUT_MS]. The first rung whose fraction drops below 10/10 is the defect location.
 *
 *  a_bareExoPlayer   ExoPlayer.Builder(context).build() + asset WAV        (baseline player)
 *  b_contentSaf      bare player + content:// SAF URI (FileProvider, as app) (isolates SAF, H5)
 *  c_factoryNoTee    PlayerFactory config (attrs/focus/noisy/MP3), no Tee   (isolates factory cfg)
 *  d_factoryTee      PlayerFactory config + TeeAudioProcessor debug capture (isolates the Tee, H3)
 *  e_fullEngine      full PlaybackEngine + state machine (SAF + engine + Tee) (the real app path)
 *
 * Results are written to `filesDir/ladder_<name>.json` (pulled by the e2e driver) and logged to
 * logcat under tag PP_LADDER. Purely diagnostic (Step 3); not part of the gate suite.
 */
class PlayIsolationLadderTest {

    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private val assetUri = "file:///android_asset/ladder_test.wav"
    private val mainHandler = Handler(Looper.getMainLooper())
    private val active = arrayOf<ExoPlayer?>(null) // current step player (main-thread-only)
    private val dumped = AtomicBoolean(false) // dump thread stacks once (first failure)

    /** Run a block on the app's main thread (ExoPlayer requires main-thread mutation); block the test thread until done. */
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

    @Test
    fun a_bareExoPlayer() {
        runStep("a_bare", { ExoPlayer.Builder(ctx).build() }, assetUri)
    }

    @Test
    fun b_contentSaf() {
        runStep("b_saf", { ExoPlayer.Builder(ctx).build() }, safUri())
    }

    @Test
    fun c_factoryNoTee() {
        runStep("c_noTee", {
            RenderersFactoryProvider.factoryFor = null
            PlayerFactory.create(ctx)
        }, assetUri)
    }

    @Test
    fun d_factoryTee() {
        runStep("d_tee", {
            RenderersFactoryProvider.factoryFor = { c, g, eq -> DebugRenderersFactory(c, g, eq) }
            PlayerFactory.create(ctx)
        }, assetUri)
    }

    @Test
    fun e_fullEngine() {
        val uri = safUri()
        var ok = 0
        val detail = StringBuilder()
        for (i in 0 until RUNS) {
            RenderersFactoryProvider.factoryFor = { c, g, eq -> DebugRenderersFactory(c, g, eq) } // engine path uses the Tee, as the app
            val engine = PlaybackEngine(ctx)
            val tile = Tile(position = 0, audioUri = uri, startMs = 0, endMs = 9000)
            onMain { engine.onTileTap(tile) }
            onMain { engine.activePlayer?.let { attachStateLog(it, "e_engine$i") } }
            val success = waitFor { engine.activePlayer?.let { it.isPlaying && it.currentPosition >= MIN_POS_MS } == true }
            if (success) ok++
            detail.append(if (success) "1" else "0")
            onMain { engine.release() }
        }
        RenderersFactoryProvider.factoryFor = null
        emit("e_engine", ok, detail.toString())
    }

    /**
     * Step 6 verification: re-run all five ladder rungs (a–e) in ONE instrument run, now that the
     * Step-4 fix (explicit prepare()) is applied to both [playOnce] (a–d) and PlaybackEngine
     * (e). Expect 10/10 on every rung. Writes the same ladder_<name>.json files the e2e driver pulls.
     */
    @Test
    fun v_ladderVerify() {
        runStep("a_bare", { ExoPlayer.Builder(ctx).build() }, assetUri)
        runStep("b_saf", { ExoPlayer.Builder(ctx).build() }, safUri())
        runStep("c_noTee", {
            RenderersFactoryProvider.factoryFor = null
            PlayerFactory.create(ctx)
        }, assetUri)
        runStep("d_tee", {
            RenderersFactoryProvider.factoryFor = { c, g, eq -> DebugRenderersFactory(c, g, eq) }
            PlayerFactory.create(ctx)
        }, assetUri)
        // e: full engine (uses the fixed startActive).
        val uri = safUri()
        var ok = 0
        val detail = StringBuilder()
        for (i in 0 until RUNS) {
            RenderersFactoryProvider.factoryFor = { c, g, eq -> DebugRenderersFactory(c, g, eq) }
            val engine = PlaybackEngine(ctx)
            val tile = Tile(position = 0, audioUri = uri, startMs = 0, endMs = 9000)
            onMain { engine.onTileTap(tile) }
            onMain { engine.activePlayer?.let { attachStateLog(it, "v_engine$i") } }
            val success = waitFor { engine.activePlayer?.let { it.isPlaying && it.currentPosition >= MIN_POS_MS } == true }
            if (success) ok++
            detail.append(if (success) "1" else "0")
            onMain { engine.release() }
        }
        RenderersFactoryProvider.factoryFor = null
        emit("e_engine", ok, detail.toString())
    }

    /**
     * Hypothesis check (MIUI background audio): launch the app's [MainActivity] to put the app in
     * the foreground, let it settle, then run the bare-player step. If this reaches 10/10 while
     * [a_bareExoPlayer] (headless, no activity) stays 0/10, the no-playout is MIUI background
     * suppression in the instrumented (headless) process — a test-environment artifact, not an app bug.
     */
    @Test
    fun f_bareWithActivity() {
        val scenario = ActivityScenario.launch(MainActivity::class.java)
        Log.i(TAG, "f: launched MainActivity, state=${scenario.state}")
        Thread.sleep(1500) // let it settle at RESUMED
        runStep("f_bareAct", { ExoPlayer.Builder(ctx).build() }, assetUri)
        scenario.close()
    }

    /**
     * Hypothesis check (setMediaItem/play re-entrancy): split `setMediaItem` and `play()` into two
     * SEPARATE main-thread messages (a real tick of the looper between them) instead of one
     * synchronous block. If this reaches 10/10 while [a_bareExoPlayer] stays 0/10, the defect is the
     * synchronous setMediaItem+play ordering in this process.
     */
    @Test
    fun g_bareSplitPlay() {
        var ok = 0
        val detail = StringBuilder()
        for (i in 0 until RUNS) {
            onMain {
                val player = ExoPlayer.Builder(ctx).build()
                attachStateLog(player, "g_split$i")
                player.setMediaItem(MediaItem.fromUri(assetUri))
                active[0] = player
            }
            onMain { active[0]?.play() } // separate main-thread message
            val success = waitFor { active[0]?.let { it.isPlaying && it.currentPosition >= MIN_POS_MS } == true }
            if (success) ok++
            detail.append(if (success) "1" else "0")
            onMain {
                active[0]?.stop()
                active[0]?.release()
                active[0] = null
            }
        }
        emit("g_split", ok, detail.toString())
    }

    /**
     * Ordering matrix (thread-dump finding: the background executor is parked — the source load is
     * never scheduled, so `play()` may not be triggering it). Try several setMediaItem/play orderings,
     * 2 attempts each, 3s timeout. Whichever reaches isPlaying+pos>=500ms is the working order.
     *
     *  same      setMediaItem + play() in ONE main-thread message (like the app's startActive).
     *  split     setMediaItem (msg 1) + play() (msg 2) — real looper tick between.
     *  prepare   setMediaItem + prepare() + play() in one message.
     *  playFirst play() (msg 1, pwr=true) + setMediaItem (msg 2).
     */
    @Test
    fun h_orderings() {
        val item = MediaItem.fromUri(assetUri)
        val sb = StringBuilder()
        for (mode in listOf("same", "split", "prepare", "playFirst")) {
            var ok = 0
            for (i in 0 until 2) {
                onMain {
                    val player = ExoPlayer.Builder(ctx).build()
                    attachStateLog(player, "$mode-$i")
                    active[0] = player
                    when (mode) {
                        "same" -> { player.setMediaItem(item); player.play() }
                        "prepare" -> { player.setMediaItem(item); player.prepare(); player.play() }
                        "split" -> player.setMediaItem(item)
                        "playFirst" -> player.play()
                    }
                }
                onMain {
                    val p = active[0] ?: return@onMain
                    when (mode) {
                        "split" -> p.play()
                        "playFirst" -> p.setMediaItem(item)
                    }
                }
                val success = waitForShort { active[0]?.let { it.isPlaying && it.currentPosition >= MIN_POS_MS } == true }
                if (success) ok++
                onMain {
                    active[0]?.stop(); active[0]?.release(); active[0] = null
                }
            }
            sb.append("$mode=$ok/2; ")
            Log.i(TAG, "h: $mode $ok/2")
        }
        emit("h_orderings", 0, sb.toString().trim().removeSuffix("; "))
    }

    /**
     * Step-4 isolation of the SECOND no-playout cause (c/d/e self-pause `pwr=false reason=2`).
     * The bare player (a/b) plays fine, but the PlayerFactory-configured player self-pauses.
     * Isolate which PlayerFactory setting does it: audio focus, becoming-noisy, or the MP3
     * media-source factory. 3 attempts each, 3s timeout.
     *
     *  noFocus      setAudioAttributes(attrs, false) — like the bare player but with the media attrs.
     *  focus        setAudioAttributes(attrs, true) — OS audio focus on (the app's 3.2/3.5 setting).
     *  focusNoisy   focus + setHandleAudioBecomingNoisy(true).
     *  mp3Source    focus + DefaultMediaSourceFactory(MP3 index-seeking) — the full PlayerFactory cfg.
     */
    @Test
    fun i_focus() {
        val item = MediaItem.fromUri(assetUri)
        val attrs = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()
        val sb = StringBuilder()
        for (mode in listOf("noFocus", "focus", "focusNoisy", "mp3Source")) {
            var ok = 0
            for (i in 0 until 3) {
                onMain {
                    val b = ExoPlayer.Builder(ctx)
                    when (mode) {
                        "noFocus" -> b.setAudioAttributes(attrs, false)
                        "focus" -> b.setAudioAttributes(attrs, true)
                        "focusNoisy" -> b.setAudioAttributes(attrs, true).setHandleAudioBecomingNoisy(true)
                        "mp3Source" -> b.setAudioAttributes(attrs, true)
                            .setMediaSourceFactory(PlayerFactory.mediaSourceFactoryFor(ctx))
                    }
                    val player = b.build()
                    attachStateLog(player, "$mode-$i")
                    active[0] = player
                    player.setMediaItem(item)
                    player.prepare()
                    player.play()
                }
                val success = waitForShort { active[0]?.let { it.isPlaying && it.currentPosition >= MIN_POS_MS } == true }
                if (success) ok++
                onMain {
                    active[0]?.stop(); active[0]?.release(); active[0] = null
                }
            }
            sb.append("$mode=$ok/3; ")
            Log.i(TAG, "i: $mode $ok/3")
        }
        emit("i_focus", 0, sb.toString().trim().removeSuffix("; "))
    }

    /**
     * Step 4 (focus fix) — is the headless self-pause (RC2) fixed by an EXPLICIT, synchronous
     * AudioManager focus request before play()? Two modes, 3 attempts each, 3 s timeout:
     * - "explicit+focus": explicit AudioManager.requestAudioFocus(GAIN) + player handleAudioFocus=true.
     * - "explicit+noFocus": explicit focus + player handleAudioFocus=false (the app manages focus).
     * Also logs the synchronous request result (GRANTED/FAILED): if the headless process denies even
     * the explicit request, focus management cannot fix it (a foreground context would be needed).
     */
    @Test
    fun j_explicitFocus() {
        val item = MediaItem.fromUri(assetUri)
        val attrs = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val aAttrs = android.media.AudioAttributes.Builder()
            .setUsage(android.media.AudioAttributes.USAGE_MEDIA)
            .setContentType(android.media.AudioAttributes.CONTENT_TYPE_MUSIC)
            .build()
        val focusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(aAttrs)
            .setOnAudioFocusChangeListener { }
            .build()
        val sb = StringBuilder()
        for (mode in listOf("explicit+focus", "explicit+noFocus")) {
            var ok = 0
            var grants = 0
            for (i in 0 until 3) {
                val rc = am.requestAudioFocus(focusRequest)
                if (rc == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) grants++
                onMain {
                    val b = ExoPlayer.Builder(ctx)
                    if (mode == "explicit+focus") b.setAudioAttributes(attrs, true)
                    else b.setAudioAttributes(attrs, false)
                    val player = b.build()
                    attachStateLog(player, "$mode-$i")
                    active[0] = player
                    player.setMediaItem(item)
                    player.prepare()
                    player.play()
                }
                val success = waitForShort { active[0]?.let { it.isPlaying && it.currentPosition >= MIN_POS_MS } == true }
                if (success) ok++
                onMain {
                    active[0]?.stop(); active[0]?.release(); active[0] = null
                }
                am.abandonAudioFocusRequest(focusRequest)
            }
            sb.append("$mode=$ok/3(grants=$grants/3); ")
            Log.i(TAG, "j: $mode $ok/3 grants=$grants/3")
        }
        emit("j_focus", 0, sb.toString().trim().removeSuffix("; "))
    }

    /** Like [waitFor] but a fixed shorter [timeoutMs] (for the fast ordering matrix). */
    private fun waitForShort(timeoutMs: Long = 3000L, check: () -> Boolean): Boolean {
        val reached = AtomicBoolean(false)
        val stop = AtomicBoolean(false)
        val main = Handler(Looper.getMainLooper())
        val ticker = object : Runnable {
            override fun run() {
                if (stop.get()) return
                if (check()) { reached.set(true); stop.set(true); return }
                main.postDelayed(this, POLL_MS)
            }
        }
        main.postDelayed(ticker, POLL_MS)
        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        while (!reached.get() && SystemClock.elapsedRealtime() < deadline) Thread.sleep(POLL_MS)
        stop.set(true)
        main.post { main.removeCallbacks(ticker) }
        return reached.get()
    }

    // --- helpers -----------------------------------------------------------

    private fun runStep(name: String, build: () -> ExoPlayer, uri: String): Int {
        var ok = 0
        val detail = StringBuilder()
        for (i in 0 until RUNS) {
            val success = playOnce(build, uri, "$name$i")
            if (success) ok++
            detail.append(if (success) "1" else "0")
        }
        RenderersFactoryProvider.factoryFor = null
        emit(name, ok, detail.toString())
        return ok
    }

    /** Build + setMediaItem + play on the main thread; observe state via a main-thread ticker (see [waitFor]). */
    private fun playOnce(build: () -> ExoPlayer, uri: String, tag: String): Boolean {
        onMain {
            val player = build()
            attachStateLog(player, tag)
            // Step-4 fix: explicit prepare() before play() (see PlaybackEngine.startActive). Without it
            // the player stays STATE_IDLE and the source load is never scheduled (no-playout root cause).
            player.setMediaItem(MediaItem.fromUri(uri))
            player.prepare()
            player.play()
            active[0] = player
        }
        val success = waitFor { active[0]?.let { it.isPlaying && it.currentPosition >= MIN_POS_MS } == true }
        if (!success && !dumped.getAndSet(true)) dumpThreads(tag)
        onMain {
            active[0]?.stop()
            active[0]?.release()
            active[0] = null
        }
        return success
    }

    /** Dump the main + ExoPlayer/audio thread stacks to PP_LADDER (to find a stuck/deadlocked thread). */
    private fun dumpThreads(tag: String) {
        var group = Thread.currentThread().threadGroup
        while (group != null && group.parent != null) group = group.parent
        if (group == null) return
        val arr = arrayOfNulls<Thread>(group.activeCount() + 16)
        group.enumerate(arr, true)
        for (t in arr) {
            if (t == null) continue
            val name = t.name
            if (name != "main" && !name.contains("ExoPlayer", true) && !name.contains("Media3", true) &&
                !name.contains("audio", true) && !name.contains("Decoder", true)) {
                continue
            }
            val st = t.stackTrace.take(6).joinToString(" <- ") { "${it.className.substringAfterLast('.')}.${it.methodName}(${it.lineNumber})" }
            Log.w(TAG, "dump[$tag] t=$name state=${t.state}\n  $st")
        }
    }

    /** Per-attempt state logging to PP_LADDER (main-thread listener): where does the player get stuck? */
    private fun attachStateLog(player: ExoPlayer, tag: String) {
        player.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                Log.i(TAG, "$tag state=${stateName(state)} pos=${player.currentPosition}ms")
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                Log.i(TAG, "$tag playing=$isPlaying pos=${player.currentPosition}ms")
            }

            override fun onPlaybackSuppressionReasonChanged(reason: Int) {
                Log.i(TAG, "$tag suppress=${suppressName(reason)}")
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                Log.i(TAG, "$tag pwr=$playWhenReady reason=$reason")
            }

            override fun onPlayerError(error: PlaybackException) {
                Log.e(TAG, "$tag ERROR comp=${error.message} code=${error.errorCode} " +
                    "name=${error.errorCodeName} cause=${error.cause}")
            }

            override fun onAudioSessionIdChanged(sessionId: Int) {
                Log.i(TAG, "$tag audioSession=$sessionId state=${stateName(player.playbackState)}")
            }
        })
    }

    private fun stateName(state: Int): String =
        when (state) {
            Player.STATE_IDLE -> "IDLE"
            Player.STATE_BUFFERING -> "BUFFERING"
            Player.STATE_READY -> "READY"
            Player.STATE_ENDED -> "ENDED"
            else -> "STATE_$state"
        }

    private fun suppressName(reason: Int): String =
        when (reason) {
            Player.PLAYBACK_SUPPRESSION_REASON_NONE -> "NONE"
            Player.PLAYBACK_SUPPRESSION_REASON_TRANSIENT_AUDIO_FOCUS_LOSS -> "TRANSIENT_FOCUS_LOSS"
            Player.PLAYBACK_SUPPRESSION_REASON_UNSUITABLE_AUDIO_ROUTE -> "UNSUITABLE_ROUTE"
            Player.PLAYBACK_SUPPRESSION_REASON_UNSUITABLE_AUDIO_OUTPUT -> "UNSUITABLE_OUTPUT"
            Player.PLAYBACK_SUPPRESSION_REASON_SCRUBBING -> "SCRUBBING"
            else -> "REASON_$reason"
        }

    /**
     * Wait until [check] returns true. ExoPlayer getters (`isPlaying`/`currentPosition`) require the
     * application (main) thread, so [check] is evaluated by a periodic ticker ON the main looper and
     * only the resulting [AtomicBoolean] flag is read from the (non-main) test thread.
     */
    private fun waitFor(check: () -> Boolean): Boolean {
        val reached = AtomicBoolean(false)
        val stop = AtomicBoolean(false)
        val main = Handler(Looper.getMainLooper())
        var probe = 0
        val ticker = object : Runnable {
            override fun run() {
                if (stop.get()) return
                if (probe % 6 == 0) {
                    // ~300ms probe (POLL_MS=50): dump the live player state on the main thread.
                    active[0]?.let { p ->
                        Log.i(TAG, "probe state=${stateName(p.playbackState)} playing=${p.isPlaying} " +
                            "pwr=${p.playWhenReady} pos=${p.currentPosition}ms session=${p.audioSessionId} " +
                            "items=${p.mediaItemCount}")
                    }
                }
                probe++
                if (check()) {
                    reached.set(true)
                    stop.set(true)
                    return
                }
                main.postDelayed(this, POLL_MS)
            }
        }
        main.postDelayed(ticker, POLL_MS)
        val deadline = SystemClock.elapsedRealtime() + TIMEOUT_MS
        while (!reached.get() && SystemClock.elapsedRealtime() < deadline) {
            Thread.sleep(POLL_MS)
        }
        stop.set(true)
        main.post { main.removeCallbacks(ticker) }
        return reached.get()
    }

    private fun emit(name: String, ok: Int, detail: String) {
        Log.i(TAG, "step=$name ok=$ok/$RUNS [$detail]")
        val json =
            "{\"step\":\"$name\",\"ok\":$ok,\"runs\":$RUNS,\"min_pos_ms\":$MIN_POS_MS," +
                "\"timeout_ms\":$TIMEOUT_MS,\"detail\":\"$detail\"}"
        File(ctx.filesDir, "ladder_$name.json").writeText(json)
    }

    /** content:// SAF URI to the asset WAV, served by the app's existing FileProvider (cache/camera). */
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
        private const val TAG = "PP_LADDER"
        private const val RUNS = 10
        private const val MIN_POS_MS = 500L
        private const val TIMEOUT_MS = 4000L
        private const val POLL_MS = 50L
    }
}
