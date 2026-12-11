package io.github.alexolvin.partypad.audio

import androidx.media3.common.Player

/**
 * Pure mapping from a [Player] `onPlayWhenReadyChanged` reason code to "treat as a
 * permanent focus loss" (3.2: FOCUS_LOST_PERMANENT). Extracted from the playback engine so
 * it is testable on the JVM (T-P4-10) without an ExoPlayer instance.
 *
 * Lives in `audio/` (not `domain/`, which must stay android/androidx-free, gate G11) because
 * it reads Media3's [Player] reason constants. Becoming-noisy and a hard audio-focus loss are
 * the two reason codes that end playback; every other reason (transient loss, remote, …) does
 * not.
 */
object PlayerEvents {

    fun focusLostReason(reason: Int): Boolean =
        reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY ||
            reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS
}
