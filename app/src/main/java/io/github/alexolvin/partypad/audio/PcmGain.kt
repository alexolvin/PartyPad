package io.github.alexolvin.partypad.audio

import io.github.alexolvin.partypad.config.StandardConstants
import io.github.alexolvin.partypad.config.Tunables
import kotlin.math.pow

/**
 * UX7 §4: the pure gain math behind [TileGainProcessor] — the linear amplitude
 * factor `10^(dB/20)` and the hard-clamped per-sample application. Split out
 * so the §4.4 overflow guard at the new +10 dB ceiling (factor ≈ 3.162) is
 * JVM-testable without Media3; the processor delegates every sample here.
 */
object PcmGain {

    /** Linear amplitude factor for [gainDbX10] (tenths of dB). */
    fun linearFactor(gainDbX10: Int): Double =
        StandardConstants.DB_BASE.pow(
            gainDbX10.toDouble() / Tunables.gainDbX10PerDb / StandardConstants.AMPLITUDE_DB_FACTOR,
        )

    /**
     * One 16-bit sample with [factor] applied, hard-clamped to
     * [-32768, 32767] — at +10 dB a full-scale input amplifies ~3.16×; without
     * the clamp the overflow would WRAP around to silence/negative values.
     */
    fun apply16(sample: Int, factor: Double): Int =
        Math.round(sample.toFloat() * factor.toFloat())
            .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())

    /** One 32-bit-float sample with [factor] applied, hard-clamped to [-1, 1]. */
    fun applyFloat(sample: Float, factor: Double): Float =
        (sample * factor.toFloat()).coerceIn(-1.0f, 1.0f)
}