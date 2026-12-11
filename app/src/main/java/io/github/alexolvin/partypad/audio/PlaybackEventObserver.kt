package io.github.alexolvin.partypad.audio

/**
 * The single engine → observability sink (4.3). Production is a no-op; the debug build
 * installs a logging implementation (via a debug [android.content.ContentProvider]) so
 * the `PP_EVT` lines are emitted only in debug builds — the release build keeps the
 * no-op and never references a debug class (gate G6). One event per line, `key=value`.
 *
 * These are observers, not an alternate execution path (4.3).
 */
interface PlaybackEventObserver {
    /** A tile was tapped (the play / open-editor gesture). */
    fun onTap(tileId: String)

    /** A playback state transition (3.2): tile id + from/to state names. */
    fun onState(tile: String, from: String, to: String)

    /** Audio playout actually began (ExoPlayer `onIsPlayingChanged(true)`). */
    fun onPlayoutStart(tileId: String)

    /** A fade started / finished (P4). */
    fun onFadeStart(t0Ns: Long, dMs: Long)
    fun onFadeEnd(tNs: Long)

    /** A fade-in ramp started / finished (UX3 §1.1): start carries t0_ns + A_ms. */
    fun onFadeInStart(t0Ns: Long, aMs: Int)
    fun onFadeInEnd(tNs: Long)

    /** Tap → playout latency (T-P4-6): tap and playout wallclock in ns (monotonic). */
    fun onLatency(tapNs: Long, playoutNs: Long)

    /** Full latency breakdown (T-P4-6): tap→prepare→ready(first decode)→playout, all in ns. */
    fun onLatencyDetail(tapNs: Long, prepareNs: Long, readyNs: Long, playoutNs: Long)

    /** A PCM capture (WAV) was written (path). */
    fun onPcmCapture(path: String)

    /** Clip bounds actually set on the player (T-P4-1/2/3): the tile's start/end in ms. */
    fun onClipStart(tileId: String, startMs: Long?, endMs: Long?)
}

/**
 * The single place that yields the [PlaybackEventObserver] for a build. Default is a
 * no-op (release); the debug build overwrites [observer] at startup.
 */
object PlaybackEventObserverProvider {

    private object Noop : PlaybackEventObserver {
        override fun onTap(tileId: String) {}
        override fun onState(tile: String, from: String, to: String) {}
        override fun onPlayoutStart(tileId: String) {}
        override fun onFadeStart(t0Ns: Long, dMs: Long) {}
        override fun onFadeEnd(tNs: Long) {}
        override fun onFadeInStart(t0Ns: Long, aMs: Int) {}
        override fun onFadeInEnd(tNs: Long) {}
        override fun onLatency(tapNs: Long, playoutNs: Long) {}
        override fun onLatencyDetail(tapNs: Long, prepareNs: Long, readyNs: Long, playoutNs: Long) {}
        override fun onPcmCapture(path: String) {}
        override fun onClipStart(tileId: String, startMs: Long?, endMs: Long?) {}
    }

    @Volatile
    var observer: PlaybackEventObserver = Noop

    fun get(): PlaybackEventObserver = observer
}
