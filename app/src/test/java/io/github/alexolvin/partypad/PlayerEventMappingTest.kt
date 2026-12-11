package io.github.alexolvin.partypad

import androidx.media3.common.Player
import io.github.alexolvin.partypad.audio.PlayerEvents
import io.github.alexolvin.partypad.domain.PlaybackEffect
import io.github.alexolvin.partypad.domain.PlaybackEvent
import io.github.alexolvin.partypad.domain.PlaybackState
import io.github.alexolvin.partypad.domain.PlaybackStateMachine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * T-P4-10: the permanent-focus-loss mapping, extracted to the pure
 * [PlayerEvents.focusLostReason] so it is testable on the JVM without an ExoPlayer
 * (gate G9: one mechanism for the reason→FOCUS_LOST_PERMANENT decision).
 *
 * Becoming-noisy and a hard focus loss are the two Media3 reason codes that must end
 * playback (3.2); the transient focus losses and the generic codes must not.
 */
class PlayerEventMappingTest {

    @Test
    fun becomingNoisy_mapsToFocusLost() {
        assertTrue(
            PlayerEvents.focusLostReason(Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY),
        )
    }

    @Test
    fun audioFocusLoss_mapsToFocusLost() {
        assertTrue(
            PlayerEvents.focusLostReason(Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS),
        )
    }

    @Test
    fun otherReasons_doNotMapToFocusLost() {
        // The remaining Media3 onPlayWhenReadyChanged reasons are not permanent focus losses.
        assertFalse(PlayerEvents.focusLostReason(Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST))
        assertFalse(PlayerEvents.focusLostReason(Player.PLAY_WHEN_READY_CHANGE_REASON_REMOTE))
        assertFalse(
            PlayerEvents.focusLostReason(Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM),
        )
        assertFalse(
            PlayerEvents.focusLostReason(Player.PLAY_WHEN_READY_CHANGE_REASON_SUPPRESSED_TOO_LONG),
        )
    }

    @Test
    fun focusLostPermanent_playing_stopsToIdle() {
        val result =
            PlaybackStateMachine.transition(
                PlaybackState.PLAYING,
                PlaybackEvent.FOCUS_LOST_PERMANENT,
                0,
            )
        assertEquals(PlaybackState.IDLE, result.state)
        assertEquals(setOf(PlaybackEffect.STOP_THIS), result.effects.toSet())
    }
}
