package io.github.alexolvin.partypad.debug

import android.util.Log
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.util.EventLogger

/**
 * Debug-only per-pool-player observability (4.3). Attached by [PlaybackEngine.playerDebugHook]
 * (set here by [DebugInitProvider]); absent from release (gate G6).
 *
 * Two listeners, two jobs (pure observation — no alternate execution path):
 *  1. A Media3 [EventLogger] (an [AnalyticsListener]) under tag `PP_EXO_<id>`: the full,
 *     human-readable stream of state changes, the audio session, and — crucially — any
 *     `onPlayerError` with its full exception stack. This is the "independent source of truth"
 *     for the no-playout investigation.
 *  2. A thin [Player.Listener] that emits structured `PP_EVT player_*` lines (via
 *     [DebugEventLog]) so the e2e driver can read a precise, per-player timeline and classify
 *     the failure (READY-but-not-playing / BUFFERING / suppressed / error).
 */
object DebugPlayerObserver {

    fun attach(player: ExoPlayer, id: String) {
        player.addAnalyticsListener(VerboseLogger(id))
        player.addListener(PpEvtListener(player, id))
    }

    // --- (1) full Media3 EventLogger ----------------------------------------

    private class VerboseLogger(private val id: String) : EventLogger() {
        private val tag = "PP_EXO_$id"

        override fun onTimelineChanged(eventTime: AnalyticsListener.EventTime, reason: Int) {
            Log.i(tag, "onTimelineChanged reason=$reason")
        }

        override fun onMediaItemTransition(
            eventTime: AnalyticsListener.EventTime,
            mediaItem: MediaItem?,
            reason: Int,
        ) {
            Log.i(tag, "onMediaItemTransition reason=$reason mediaId=${mediaItem?.mediaId}")
        }

        override fun onPlaybackStateChanged(eventTime: AnalyticsListener.EventTime, playbackState: Int) {
            Log.i(tag, "onPlaybackStateChanged state=${stateName(playbackState)}")
        }

        override fun onPlayWhenReadyChanged(
            eventTime: AnalyticsListener.EventTime,
            playWhenReady: Boolean,
            reason: Int,
        ) {
            Log.i(tag, "onPlayWhenReadyChanged pwr=$playWhenReady reason=$reason")
        }

        override fun onIsPlayingChanged(eventTime: AnalyticsListener.EventTime, isPlaying: Boolean) {
            Log.i(tag, "onIsPlayingChanged isPlaying=$isPlaying")
        }

        override fun onPlaybackSuppressionReasonChanged(
            eventTime: AnalyticsListener.EventTime,
            reason: Int,
        ) {
            Log.i(tag, "onPlaybackSuppressionReasonChanged reason=${suppressionName(reason)}")
        }

        override fun onAudioSessionIdChanged(eventTime: AnalyticsListener.EventTime, audioSessionId: Int) {
            Log.i(tag, "onAudioSessionIdChanged id=$audioSessionId")
        }

        override fun onPlayerError(eventTime: AnalyticsListener.EventTime, error: PlaybackException) {
            Log.e(tag, "onPlayerError component=${error.message} code=${error.errorCode} name=${error.errorCodeName}")
            Log.e(tag, "onPlayerError cause stack:\n${error.cause?.stackTraceToString() ?: "null"}")
        }
    }

    // --- (2) structured PP_EVT timeline -------------------------------------

    private class PpEvtListener(private val player: ExoPlayer, private val id: String) :
        Player.Listener {

        override fun onPlaybackStateChanged(playbackState: Int) {
            DebugEventLog.playerState(id, stateName(playbackState), player.currentPosition)
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            DebugEventLog.playerPwr(id, playWhenReady, reason)
        }

        override fun onPlaybackSuppressionReasonChanged(reason: Int) {
            DebugEventLog.playerSuppression(id, suppressionName(reason))
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            DebugEventLog.playerPlaying(id, isPlaying, player.currentPosition)
        }

        override fun onPlayerError(error: PlaybackException) {
            DebugEventLog.playerError(id, error.message ?: "-", error.errorCode, error.errorCodeName)
        }
    }

    // --- name mapping --------------------------------------------------------

    private fun stateName(state: Int): String =
        when (state) {
            Player.STATE_IDLE -> "IDLE"
            Player.STATE_BUFFERING -> "BUFFERING"
            Player.STATE_READY -> "READY"
            Player.STATE_ENDED -> "ENDED"
            else -> "STATE_$state"
        }

    private fun suppressionName(reason: Int): String =
        when (reason) {
            Player.PLAYBACK_SUPPRESSION_REASON_NONE -> "NONE"
            Player.PLAYBACK_SUPPRESSION_REASON_TRANSIENT_AUDIO_FOCUS_LOSS -> "TRANSIENT_AUDIO_FOCUS_LOSS"
            Player.PLAYBACK_SUPPRESSION_REASON_UNSUITABLE_AUDIO_ROUTE -> "UNSUITABLE_AUDIO_ROUTE"
            Player.PLAYBACK_SUPPRESSION_REASON_UNSUITABLE_AUDIO_OUTPUT -> "UNSUITABLE_AUDIO_OUTPUT"
            Player.PLAYBACK_SUPPRESSION_REASON_SCRUBBING -> "SCRUBBING"
            else -> "REASON_$reason"
        }
}
