package io.github.alexolvin.partypad

import io.github.alexolvin.partypad.audio.PlaybackEngine
import io.github.alexolvin.partypad.domain.PlaybackEffect
import io.github.alexolvin.partypad.domain.PlaybackEvent
import io.github.alexolvin.partypad.domain.PlaybackState
import io.github.alexolvin.partypad.domain.PlaybackStateMachine
import io.github.alexolvin.partypad.domain.isActive
import io.github.alexolvin.partypad.domain.isFading
import java.io.File
import java.util.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * T-P1-5: the playback state machine.
 *  (a) exhaustive (state, event) check against the 3.2 table;
 *  (b) the "≤1 active + ≤1 fading" invariant on 10,000 random event applications
 *      (seed from tools/e2e/criteria.yaml, per the spec).
 */
/** The tile's own fade-out duration used by the table-3.2 rows below (D > 0). */
private const val FADE_MS = 2000

class PlaybackStateMachineTest {

    // Reference (state, event) -> (state, effects-set), transcribed from table 3.2.
    private val expected: Map<PlaybackState, Map<PlaybackEvent, Pair<PlaybackState, Set<PlaybackEffect>>>> =
        buildMap {
            put(
                PlaybackState.IDLE,
                buildMap {
                    put(
                        PlaybackEvent.SHORT_TAP_AVAILABLE,
                        PlaybackState.STARTING to setOf(
                            PlaybackEffect.START_THIS,
                            PlaybackEffect.FADE_ACTIVE_OTHER,
                            PlaybackEffect.STOP_FADING_OTHER,
                        ),
                    )
                    put(PlaybackEvent.SHORT_TAP_UNAVAILABLE, PlaybackState.IDLE to setOf(PlaybackEffect.OPEN_EDITOR))
                    put(PlaybackEvent.LONG_TAP, PlaybackState.IDLE to setOf(PlaybackEffect.OPEN_EDITOR))
                    for (e in listOf(
                        PlaybackEvent.PLAYOUT_STARTED,
                        PlaybackEvent.CLIP_ENDED,
                        PlaybackEvent.FADE_COMPLETED,
                        PlaybackEvent.PLAYER_ERROR,
                        PlaybackEvent.APP_TO_BACKGROUND,
                        PlaybackEvent.FOCUS_LOST_PERMANENT,
                        PlaybackEvent.OTHER_TILE_TAPPED,
                        PlaybackEvent.FADE_AT_CLIP_END,
                    )) {
                        put(e, PlaybackState.IDLE to emptySet())
                    }
                },
            )
            put(
                PlaybackState.STARTING,
                buildMap {
                    // DS3 §2.1: long tap opens the editor in every state, playback continues.
                    put(PlaybackEvent.LONG_TAP, PlaybackState.STARTING to setOf(PlaybackEffect.OPEN_EDITOR))
                    put(PlaybackEvent.PLAYOUT_STARTED, PlaybackState.PLAYING to emptySet())
                    put(
                        PlaybackEvent.PLAYER_ERROR,
                        PlaybackState.IDLE to setOf(PlaybackEffect.STOP_THIS, PlaybackEffect.NOTIFY_ERROR),
                    )
                    put(PlaybackEvent.APP_TO_BACKGROUND, PlaybackState.IDLE to setOf(PlaybackEffect.STOP_THIS))
                    put(PlaybackEvent.FOCUS_LOST_PERMANENT, PlaybackState.IDLE to setOf(PlaybackEffect.STOP_THIS))
                    for (e in listOf(
                        PlaybackEvent.SHORT_TAP_AVAILABLE,
                        PlaybackEvent.SHORT_TAP_UNAVAILABLE,
                        PlaybackEvent.CLIP_ENDED,
                        PlaybackEvent.FADE_COMPLETED,
                    )) {
                        put(e, PlaybackState.STARTING to emptySet())
                    }
                    put(
                        PlaybackEvent.OTHER_TILE_TAPPED,
                        PlaybackState.FADING to setOf(PlaybackEffect.STOP_FADING_OTHER, PlaybackEffect.FADE_THIS),
                    )
                    put(
                        PlaybackEvent.FADE_AT_CLIP_END,
                        PlaybackState.FADING to setOf(PlaybackEffect.STOP_FADING_OTHER, PlaybackEffect.FADE_THIS),
                    )
                },
            )
            put(
                PlaybackState.PLAYING,
                buildMap {
                    put(
                        PlaybackEvent.SHORT_TAP_AVAILABLE,
                        PlaybackState.FADING to setOf(PlaybackEffect.FADE_THIS, PlaybackEffect.STOP_FADING_OTHER),
                    )
                    // DS3 §2.1: long tap opens the editor, playback continues.
                    put(PlaybackEvent.LONG_TAP, PlaybackState.PLAYING to setOf(PlaybackEffect.OPEN_EDITOR))
                    put(PlaybackEvent.CLIP_ENDED, PlaybackState.IDLE to emptySet())
                    put(
                        PlaybackEvent.PLAYER_ERROR,
                        PlaybackState.IDLE to setOf(PlaybackEffect.STOP_THIS, PlaybackEffect.NOTIFY_ERROR),
                    )
                    put(
                        PlaybackEvent.APP_TO_BACKGROUND,
                        PlaybackState.FADING to setOf(PlaybackEffect.FADE_THIS, PlaybackEffect.STOP_FADING_OTHER),
                    )
                    put(PlaybackEvent.FOCUS_LOST_PERMANENT, PlaybackState.IDLE to setOf(PlaybackEffect.STOP_THIS))
                    for (e in listOf(
                        PlaybackEvent.SHORT_TAP_UNAVAILABLE,
                        PlaybackEvent.PLAYOUT_STARTED,
                        PlaybackEvent.FADE_COMPLETED,
                    )) {
                        put(e, PlaybackState.PLAYING to emptySet())
                    }
                    put(
                        PlaybackEvent.OTHER_TILE_TAPPED,
                        PlaybackState.FADING to setOf(PlaybackEffect.STOP_FADING_OTHER, PlaybackEffect.FADE_THIS),
                    )
                    put(
                        PlaybackEvent.FADE_AT_CLIP_END,
                        PlaybackState.FADING to setOf(PlaybackEffect.STOP_FADING_OTHER, PlaybackEffect.FADE_THIS),
                    )
                },
            )
            put(
                PlaybackState.FADING,
                buildMap {
                    put(
                        PlaybackEvent.SHORT_TAP_AVAILABLE,
                        PlaybackState.STARTING to setOf(PlaybackEffect.START_THIS, PlaybackEffect.FADE_ACTIVE_OTHER),
                    )
                    // DS3 §2.1: long tap opens the editor, the fade tail continues.
                    put(PlaybackEvent.LONG_TAP, PlaybackState.FADING to setOf(PlaybackEffect.OPEN_EDITOR))
                    put(PlaybackEvent.CLIP_ENDED, PlaybackState.IDLE to emptySet())
                    put(PlaybackEvent.FADE_COMPLETED, PlaybackState.IDLE to emptySet())
                    put(
                        PlaybackEvent.PLAYER_ERROR,
                        PlaybackState.IDLE to setOf(PlaybackEffect.STOP_THIS, PlaybackEffect.NOTIFY_ERROR),
                    )
                    put(PlaybackEvent.FOCUS_LOST_PERMANENT, PlaybackState.IDLE to setOf(PlaybackEffect.STOP_THIS))
                    for (e in listOf(
                        PlaybackEvent.SHORT_TAP_UNAVAILABLE,
                        PlaybackEvent.PLAYOUT_STARTED,
                        PlaybackEvent.APP_TO_BACKGROUND,
                        PlaybackEvent.FADE_AT_CLIP_END,
                    )) {
                        put(e, PlaybackState.FADING to emptySet())
                    }
                    put(PlaybackEvent.OTHER_TILE_TAPPED, PlaybackState.IDLE to emptySet())
                },
            )
        }

    @Test
    fun exhaustive_matchesTable32() {
        for (state in PlaybackState.values()) {
            for (event in PlaybackEvent.values()) {
                val actual = PlaybackStateMachine.transition(state, event, FADE_MS)
                val (expState, expEffects) = expected.getValue(state).getValue(event)
                assertEquals("state for $state + $event", expState, actual.state)
                assertEquals("effects for $state + $event", expEffects, actual.effects.toSet())
            }
        }
    }

    /**
     * UX3 §1.2: with the tile's own `D = 0` the fade-out rows collapse to the
     * instant-stop rows — PLAYING/STARTING → IDLE with STOP_THIS, no FADING.
     */
    @Test
    fun zeroFadeOutMs_selectsInstantStopRows() {
        for (event in listOf(
            PlaybackEvent.SHORT_TAP_AVAILABLE,
            PlaybackEvent.APP_TO_BACKGROUND,
            PlaybackEvent.OTHER_TILE_TAPPED,
        )) {
            val fromPlaying = PlaybackStateMachine.transition(PlaybackState.PLAYING, event, 0)
            assertEquals("PLAYING + $event with D=0", PlaybackState.IDLE, fromPlaying.state)
            assertEquals("PLAYING + $event with D=0 effects", listOf(PlaybackEffect.STOP_THIS), fromPlaying.effects)
        }
        val fromStarting = PlaybackStateMachine.transition(PlaybackState.STARTING, PlaybackEvent.OTHER_TILE_TAPPED, 0)
        assertEquals(PlaybackState.IDLE, fromStarting.state)
        assertEquals(listOf(PlaybackEffect.STOP_THIS), fromStarting.effects)
        // The same rows with D > 0 stay FADING (covered by the exhaustive table).
        val withFade = PlaybackStateMachine.transition(PlaybackState.PLAYING, PlaybackEvent.SHORT_TAP_AVAILABLE, FADE_MS)
        assertEquals(PlaybackState.FADING, withFade.state)
    }

    @Test
    fun invariant_atMostOneActiveOneFading_10kRandomEvents() {
        val seed = readSeed()
        assertTrue("seed from criteria.yaml", seed > 0L)
        val n = io.github.alexolvin.partypad.config.Tunables.totalTiles
        val rand = Random(seed)
        val states = Array(n) { PlaybackState.IDLE }
        repeat(10_000) {
            val tile = rand.nextInt(n)
            val event = PlaybackEvent.values()[rand.nextInt(PlaybackEvent.values().size)]
            applyEvent(states, tile, event)
            val active = states.count { it.isActive }
            val fading = states.count { it.isFading }
            assertTrue("≤1 active violated (active=$active) at event $it", active <= 1)
            assertTrue("≤1 fading violated (fading=$fading) at event $it", fading <= 1)
        }
    }

    /**
     * Engine state-tracking self-test: tap → PLAYOUT_STARTED → APP_TO_BACKGROUND
     * must yield PLAYING → FADING with FADE_THIS.
     *
     * Self-test: on the old code (currentState stuck at STARTING), step 3 would be
     * STARTING + APP_TO_BACKGROUND → IDLE (STOP_THIS), and this test fails.
     */
    @Test
    fun engineTrackState_tapPlayoutBackground_givesFadingWithFadeThis() {
        var currentState = PlaybackState.IDLE

        // Step 1: tap → STARTING
        var result = PlaybackStateMachine.transition(currentState, PlaybackEvent.SHORT_TAP_AVAILABLE, FADE_MS)
        assertEquals(PlaybackState.STARTING, result.state)
        assertTrue(PlaybackEffect.START_THIS in result.effects)
        currentState = PlaybackEngine.trackState(hasTile = true, currentState, result.state)
        assertEquals(PlaybackState.STARTING, currentState)

        // Step 2: PLAYOUT_STARTED → PLAYING
        result = PlaybackStateMachine.transition(currentState, PlaybackEvent.PLAYOUT_STARTED, FADE_MS)
        assertEquals(PlaybackState.PLAYING, result.state)
        currentState = PlaybackEngine.trackState(hasTile = true, currentState, result.state)
        assertEquals(PlaybackState.PLAYING, currentState)

        // Step 3: APP_TO_BACKGROUND → FADING (FADE_THIS)
        result = PlaybackStateMachine.transition(currentState, PlaybackEvent.APP_TO_BACKGROUND, FADE_MS)
        assertEquals(PlaybackState.FADING, result.state)
        assertTrue(PlaybackEffect.FADE_THIS in result.effects)
        currentState = PlaybackEngine.trackState(hasTile = true, currentState, result.state)
        assertEquals(PlaybackState.FADING, currentState)
    }

    /** Apply (tile, event) via the machine, resolving cross-tile effects. */
    private fun applyEvent(states: Array<PlaybackState>, tile: Int, event: PlaybackEvent) {
        val activeOther = states.indices.firstOrNull { it != tile && states[it].isActive }
        val fadingOther = states.indices.firstOrNull { it != tile && states[it].isFading }
        val transition = PlaybackStateMachine.transition(states[tile], event, FADE_MS)
        if (PlaybackEffect.FADE_ACTIVE_OTHER in transition.effects && activeOther != null) {
            states[activeOther] = PlaybackState.FADING
        }
        if (PlaybackEffect.STOP_FADING_OTHER in transition.effects && fadingOther != null) {
            states[fadingOther] = PlaybackState.IDLE
        }
        states[tile] = transition.state
    }

    private fun readSeed(): Long {
        var dir: File? = File(".").absoluteFile
        while (dir != null) {
            val f = File(dir, "tools/e2e/criteria.yaml")
            if (f.exists()) {
                Regex("seed_state_machine:\\s*(\\d+)").find(f.readText())
                    ?: error("seed_state_machine not found in criteria.yaml")
                return Regex("seed_state_machine:\\s*(\\d+)").find(f.readText())!!.groupValues[1].toLong()
            }
            dir = dir.parentFile
        }
        error("criteria.yaml not found walking up from ${File(".").absoluteFile}")
    }
}
