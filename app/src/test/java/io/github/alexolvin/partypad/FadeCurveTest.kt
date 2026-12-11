package io.github.alexolvin.partypad

import io.github.alexolvin.partypad.domain.FadeCurve
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * P4 fade curve (domain/FadeCurve.kt): the gain is linear in dB from 0 down to the
 * floor over the duration, and the linear volume is `10^(gainDb / 20)`. Pure JVM —
 * no Android. `floorDb` is [Tunables-like] -60.0 dB (the spec's `fadeFloorDb`).
 */
class FadeCurveTest {

    private val floorDb = -60.0
    private val d = 2.0 // any duration; the curve is a function of elapsed/duration

    @Test
    fun `volume at t0 is unity`() {
        assertEquals(1.0, FadeCurve.volumeAt(0.0, d, floorDb), 1e-12)
    }

    @Test
    fun `volume at duration is the floor in linear form`() {
        // 10^(fadeFloorDb / 20)
        val want = Math.pow(10.0, floorDb / 20.0)
        assertEquals(want, FadeCurve.volumeAt(d, d, floorDb), 1e-12)
    }

    @Test
    fun `midpoint is 10 of fadeFloorDb over 40`() {
        // gain at t = D/2 is fadeFloorDb/2  ->  10^((fadeFloorDb/2) / 20) = 10^(fadeFloorDb/40)
        val want = Math.pow(10.0, floorDb / 40.0)
        assertEquals(want, FadeCurve.volumeAt(d / 2.0, d, floorDb), 1e-12)
    }

    @Test
    fun `volume is monotonically non-increasing over the fade`() {
        val v1 = FadeCurve.volumeAt(0.25 * d, d, floorDb)
        val v2 = FadeCurve.volumeAt(0.50 * d, d, floorDb)
        val v3 = FadeCurve.volumeAt(0.75 * d, d, floorDb)
        assertTrue("expected v1 > v2 > v3 but was $v1,$v2,$v3", v1 > v2 && v2 > v3)
        assertTrue("volume must stay positive", v3 > 0.0)
    }

    @Test
    fun `isComplete only after the duration`() {
        assertFalse(FadeCurve.isComplete(0.9 * d, d))
        assertFalse(FadeCurve.isComplete(0.0, d))
        assertTrue(FadeCurve.isComplete(d, d))
        assertTrue(FadeCurve.isComplete(2.0 * d, d))
    }

    @Test
    fun `zero duration clamps to the floor`() {
        assertEquals(Math.pow(10.0, floorDb / 20.0), FadeCurve.volumeAt(1.0, 0.0, floorDb), 1e-12)
    }
}
