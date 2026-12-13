package io.github.alexolvin.partypad

import io.github.alexolvin.partypad.config.Tunables
import io.github.alexolvin.partypad.domain.GainSnap
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * UX7 §3: the zero-snap rule — inside ±[Tunables.gainZeroZoneDbX10] (±0.5 dB)
 * the value snaps to 0 dB, outside it passes through. The zone edges are
 * inside (a ±0.5 dB step value snaps to 0). §4: the range pins at −5.0…+10.0.
 */
class GainSnapTest {

    @Test
    fun zone_edges_are_inside() {
        val z = Tunables.gainZeroZoneDbX10
        assertTrue(GainSnap.inZeroZone(0))
        assertTrue(GainSnap.inZeroZone(z))
        assertTrue(GainSnap.inZeroZone(-z))
        assertFalse(GainSnap.inZeroZone(z + 1))
        assertFalse(GainSnap.inZeroZone(-z - 1))
    }

    @Test
    fun snap_zero_inside_zone() {
        for (v in listOf(0, 1, 4, 5, -1, -4, -5)) {
            assertEquals("snap($v)", 0, GainSnap.snapDbX10(v))
        }
    }

    @Test
    fun snap_passes_outside_zone() {
        for (v in listOf(6, 50, 100, -6, -50)) {
            assertEquals("snap($v)", v, GainSnap.snapDbX10(v))
        }
    }

    @Test
    fun range_is_minus5_to_plus10_db() {
        assertEquals(-50, Tunables.gainMinDbX10)
        assertEquals(100, Tunables.gainMaxDbX10)
    }
}