package io.github.alexolvin.partypad

import io.github.alexolvin.partypad.audio.PcmGain
import io.github.alexolvin.partypad.config.Tunables
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * UX7 §4.4: the overflow guard at the +10 dB ceiling — the linear factor is
 * 10^(10/20) ≈ 3.162, so full-scale input amplifies ~3.16×. Without the hard
 * clamp a 16-bit overflow WRAPS around to silence or negative values; the
 * float path must stay inside [-1, 1]. Unity gain is the identity.
 */
class PcmGainTest {

    private val maxFactor = PcmGain.linearFactor(Tunables.gainMaxDbX10)

    @Test
    fun linear_factor_is_ten_to_the_db_over_20() {
        assertEquals(1.0, PcmGain.linearFactor(0), 1e-9)
        assertEquals(1.258925, PcmGain.linearFactor(20), 1e-6) // +2.0 dB
        assertEquals(0.501187, PcmGain.linearFactor(-60), 1e-6) // −6.0 dB
        assertEquals(0.562341, PcmGain.linearFactor(-50), 1e-6) // −5.0 dB (floor)
        assertEquals(3.162278, PcmGain.linearFactor(100), 1e-6) // +10.0 dB (ceiling)
    }

    @Test
    fun float_full_scale_clamps_no_wrap() {
        assertEquals(1.0f, PcmGain.applyFloat(1.0f, maxFactor), 0f)
        assertEquals(-1.0f, PcmGain.applyFloat(-1.0f, maxFactor), 0f)
        assertEquals(0.790569f, PcmGain.applyFloat(0.25f, maxFactor), 1e-6f)
    }

    @Test
    fun sixteen_bit_full_scale_clamps_no_wraparound() {
        assertEquals(32767, PcmGain.apply16(32767, maxFactor))
        assertEquals(-32768, PcmGain.apply16(-32768, maxFactor))
        // Unclamped: 32767 × 3.1623 ≈ 103618 would wrap negative in 16-bit.
        assertEquals(32767, PcmGain.apply16(20000, maxFactor))
        val mid = PcmGain.apply16(5000, maxFactor)
        assertEquals(15811, mid)
        assertTrue(
            "no wrap: $mid",
            mid in Short.MIN_VALUE.toInt()..Short.MAX_VALUE.toInt(),
        )
    }

    @Test
    fun full_scale_sine_at_plus_10_db_keeps_format_and_sign() {
        // UX7 §4.3 (task example): a 0 dBFS sine (peak 32767) through +10 dB —
        // every output sample stays inside the 16-bit format and keeps the
        // input's sign; an overflow would wrap around and flip it (the loud
        // crackle at a party). [TileGainProcessor] runs every sample through
        // this very function, so the guard covers the playback path.
        val n = 4096
        val peak = Short.MAX_VALUE.toInt() // 32767 = 0 dBFS
        for (i in 0 until n) {
            val sample = (peak * sin(2.0 * PI * i / n)).roundToInt()
            val out = PcmGain.apply16(sample, maxFactor)
            assertTrue("sample $i inside format: $out", out in -32768..32767)
            if (sample > 0) assertTrue("positive sign kept at $i: $out", out > 0)
            if (sample < 0) assertTrue("negative sign kept at $i: $out", out < 0)
            if (sample == 0) assertEquals("silence stays silence at $i", 0, out)
            // Float path, same guarantee: inside [-1, 1], sign kept.
            val fOut = PcmGain.applyFloat(sample / peak.toFloat(), maxFactor)
            assertTrue("float sample $i in range: $fOut", fOut in -1.0f..1.0f)
            if (sample > 0) assertTrue("float sign kept at $i", fOut > 0f)
            if (sample < 0) assertTrue("float sign kept at $i", fOut < 0f)
        }
    }

    @Test
    fun unity_gain_is_identity() {
        for (s in listOf(0, 1, -1, 12345, -32768, 32767)) {
            assertEquals("apply16($s)", s, PcmGain.apply16(s, 1.0))
        }
        for (f in listOf(0f, 1f, -1f, 0.25f)) {
            assertEquals("applyFloat($f)", f, PcmGain.applyFloat(f, 1.0), 0f)
        }
    }
}