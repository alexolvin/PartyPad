package io.github.alexolvin.partypad.debug

import io.github.alexolvin.partypad.audio.PlaybackEventObserver

/**
 * Debug implementation of [PlaybackEventObserver] — logs every engine event as a `PP_EVT` line
 * (4.3). Installed by [DebugInitProvider] at startup; absent from release (gate G6).
 */
class DebugPlaybackEventObserver : PlaybackEventObserver {
    override fun onTap(tileId: String) = DebugEventLog.tap(tileId)
    override fun onState(tile: String, from: String, to: String) = DebugEventLog.state(tile, from, to)
    override fun onPlayoutStart(tileId: String) = DebugEventLog.playoutStart(tileId)
    override fun onFadeStart(t0Ns: Long, dMs: Long) = DebugEventLog.fadeStart(t0Ns, dMs)
    override fun onFadeEnd(tNs: Long) = DebugEventLog.fadeEnd(tNs)
    override fun onFadeInStart(t0Ns: Long, aMs: Int) = DebugEventLog.fadeInStart(t0Ns, aMs)
    override fun onFadeInEnd(tNs: Long) = DebugEventLog.fadeInEnd(tNs)
    override fun onLatency(tapNs: Long, playoutNs: Long) = DebugEventLog.latency(tapNs, playoutNs)
    override fun onLatencyDetail(tapNs: Long, prepareNs: Long, readyNs: Long, playoutNs: Long) =
        DebugEventLog.latencyDetail(tapNs, prepareNs, readyNs, playoutNs)
    override fun onPcmCapture(path: String) = DebugEventLog.pcmCapture(path)
    override fun onClipStart(tileId: String, startMs: Long?, endMs: Long?) =
        DebugEventLog.clipStart(tileId, startMs, endMs)
}
