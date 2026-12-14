package io.github.alexolvin.partypad

import io.github.alexolvin.partypad.domain.Tile
import io.github.alexolvin.partypad.domain.clipSeconds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** PLAY1 §2: the tile's corner badge — the clip length in whole seconds. */
class ClipSecondsTest {

    @Test
    fun spanDropsTheFraction() {
        val tile = Tile(position = 0, audioUri = "content://audio/1", startMs = 1500, endMs = 65400)
        assertEquals(63L, tile.clipSeconds())
    }

    @Test
    fun withoutBoundariesFallsBackToTheWholeFile() {
        val tile = Tile(position = 0, audioUri = "content://audio/1", audioDurationMs = 12700)
        assertEquals(12L, tile.clipSeconds())
    }

    @Test
    fun openStartMeansZeroBasedSpan() {
        val tile = Tile(position = 0, audioUri = "content://audio/1", endMs = 5900)
        assertEquals(5L, tile.clipSeconds())
    }

    @Test
    fun subSecondSpanIsZero() {
        val tile = Tile(position = 0, audioUri = "content://audio/1", startMs = 0, endMs = 999)
        assertEquals(0L, tile.clipSeconds())
    }

    @Test
    fun noAudioMeansNoBadge() {
        assertNull(Tile(position = 0).clipSeconds())
    }

    @Test
    fun emptyOrInvertedSpanMeansNoBadge() {
        assertNull(
            Tile(position = 0, audioUri = "content://audio/1", startMs = 5, endMs = 5)
                .clipSeconds(),
        )
        assertNull(
            Tile(position = 0, audioUri = "content://audio/1", startMs = 9, endMs = 4)
                .clipSeconds(),
        )
    }
}