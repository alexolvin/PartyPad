package io.github.alexolvin.partypad.debug

import android.util.Log

/**
 * Debug-only observability (4.3): logcat lines tagged `PP_EVT`, `key=value` form,
 * one event per line. Absent from release builds (gate G6). These are observers,
 * not an alternate execution path.
 */
object DebugEventLog {

    private const val TAG = "PP_EVT"

    /** A tile was tapped (the play / open-editor gesture). */
    fun tap(tileId: String) = log("tap tile=$tileId")

    /** A playback state transition (3.2): tile id + from/to state names. */
    fun state(tile: String, from: String, to: String) = log("state tile=$tile from=$from to=$to")

    /** Audio playout actually began (from ExoPlayer's `onIsPlayingChanged(true)`). */
    fun playoutStart(tileId: String) = log("playout_start tile=$tileId")

    /** A tile's audio URI failed the availability check (3.8): the badge flips. */
    fun availability(tileId: String, available: Boolean) =
        log("availability tile=$tileId available=$available")

    /** A fade started / finished (P4). */
    fun fadeStart(t0Ns: Long, dMs: Long) = log("fade_start t0_ns=$t0Ns D_ms=$dMs")
    fun fadeEnd(tNs: Long) = log("fade_end t_ns=$tNs")

    /** A fade-in ramp started / finished (UX3 §1.1). */
    fun fadeInStart(t0Ns: Long, aMs: Int) = log("fade_in_start t0_ns=$t0Ns A_ms=$aMs")
    fun fadeInEnd(tNs: Long) = log("fade_in_end t_ns=$tNs")

    /** Tap → playout latency (T-P4-6): both wallclocks in ns (monotonic). */
    fun latency(tapNs: Long, playoutNs: Long) = log("latency tap_ns=$tapNs playout_ns=$playoutNs")

    /** Full latency breakdown (T-P4-6): tap→prepare→ready→playout in ns (monotonic). */
    fun latencyDetail(tapNs: Long, prepareNs: Long, readyNs: Long, playoutNs: Long) =
        log("latency_detail tap_ns=$tapNs prepare_ns=$prepareNs ready_ns=$readyNs playout_ns=$playoutNs")

    /** A PCM capture WAV was written under [prefix] (the driver pulls `prefix_0001.wav`). */
    fun pcmCapture(prefix: String) = log("pcm_capture path=$prefix")

    /** Clip bounds set on the player (T-P4-1/2/3): actual start/end in ms. */
    fun clipStart(tileId: String, startMs: Long?, endMs: Long?) =
        log("clip_start tile=$tileId start_ms=$startMs end_ms=$endMs")

    // --- per-pool-player diagnostics (no-playout investigation, P4) ---------
    // One line per ExoPlayer callback, tagged with the pool player id so a stuck
    // prepare / lost focus / swallowed error is visible in the structured timeline.

    /** ExoPlayer `onPlaybackStateChanged`: player id + state name + position. */
    fun playerState(pid: String, state: String, posMs: Long) =
        log("player_state pid=$pid state=$state pos_ms=$posMs")

    /** ExoPlayer `onPlayWhenReadyChanged`: player id + flag + reason code. */
    fun playerPwr(pid: String, playWhenReady: Boolean, reason: Int) =
        log("player_pwr pid=$pid pwr=$playWhenReady reason=$reason")

    /** ExoPlayer `onPlaybackSuppressionReasonChanged`: player id + reason name. */
    fun playerSuppression(pid: String, reason: String) =
        log("player_suppress pid=$pid reason=$reason")

    /** ExoPlayer `onIsPlayingChanged`: player id + flag + position. */
    fun playerPlaying(pid: String, isPlaying: Boolean, posMs: Long) =
        log("player_playing pid=$pid playing=$isPlaying pos_ms=$posMs")

    /** ExoPlayer `onPlayerError`: player id + error type/code + message (summary). */
    fun playerError(pid: String, errorType: String, errorCode: Int, message: String) =
        log("player_error pid=$pid type=$errorType code=$errorCode msg=$message")

    private fun log(msg: String) {
        Log.i(TAG, msg)
    }
}
