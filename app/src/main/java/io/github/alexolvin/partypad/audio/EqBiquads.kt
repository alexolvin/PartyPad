package io.github.alexolvin.partypad.audio

import io.github.alexolvin.partypad.config.StandardConstants.COEFF_A1
import io.github.alexolvin.partypad.config.StandardConstants.COEFF_A2
import io.github.alexolvin.partypad.config.StandardConstants.COEFF_B2
import io.github.alexolvin.partypad.config.StandardConstants.DB_BASE
import io.github.alexolvin.partypad.config.StandardConstants.EQ_A_DIVISOR
import io.github.alexolvin.partypad.config.StandardConstants.EQ_COEFFS_PER_BAND
import io.github.alexolvin.partypad.config.StandardConstants.TWO
import io.github.alexolvin.partypad.config.Tunables
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.pow

/**
 * UX12 §2 / EQ2: the seven-band parametric EQ coefficient math — the Audio EQ
 * Cookbook (W3C, https://www.w3.org/TR/audio-eq-cookbook/, Bristow-Johnson),
 * copied locally in evidence/UX12/cookbook/ (sha256 in SHA256SUMS.txt).
 *
 * Band kinds follow the band order ([Tunables.eqBandFreqsHz]):
 * band 0 low-shelf (60 Hz), bands 1..5 peaking with Q = 0.9 (150/400/1000/
 * 2500/6300 Hz), band 6 high-shelf (14 kHz) — EQ2 widened the middle from
 * three to five bands. The shelves use the cookbook's S case with
 * S = 1 (the steepest monotone shelf); the peaking bands the Q case.
 *
 * Formula sources (cookbook sections «peakingEQ», «lowShelf», «highShelf»):
 *   A = 10^(dBgain/40);  ω0 = 2π·f0/Fs
 *   α(Q case)  = sin ω0 / (2Q)
 *   α(S case)  = sin ω0 / 2 · √((A + 1/A)(1/S − 1) + 2)
 *   peakingEQ:  b0 = 1 + αA, b1 = −2 cos ω0, b2 = 1 − αA,
 *               a0 = 1 + α/A, a1 = −2 cos ω0, a2 = 1 − α/A
 *   lowShelf:   b0 = A((A+1) − (A−1)cos ω0 + 2√A α),
 *               b1 = 2A((A−1) − (A+1)cos ω0),
 *               b2 = A((A+1) − (A−1)cos ω0 − 2√A α),
 *               a0 = (A+1) + (A−1)cos ω0 + 2√A α,
 *               a1 = −2((A−1) + (A+1)cos ω0),
 *               a2 = (A+1) + (A−1)cos ω0 − 2√A α
 *   highShelf:  b0 = A((A+1) + (A−1)cos ω0 + 2√A α),
 *               b1 = −2A((A−1) + (A+1)cos ω0),
 *               b2 = A((A+1) + (A−1)cos ω0 − 2√A α),
 *               a0 = (A+1) − (A−1)cos ω0 + 2√A α,
 *               a1 = 2((A−1) − (A+1)cos ω0),
 *               a2 = (A+1) − (A−1)cos ω0 − 2√A α
 *
 * The six coefficients are normalised by a0 (the cookbook's Direct Form 1,
 * eq. «direct-form-1») and stored as five floats per band: b0, b1, b2, a1, a2.
 *
 * Pure Kotlin — no android.* (gate G11); the difference equation itself lives
 * in [EqBiquadState] so [TileEqProcessor] stays a thin Media3 wrapper.
 */
object EqBiquads {

    /** Five normalised coefficients per band: b0, b1, b2, a1, a2. */
    const val COEFFS_PER_BAND = EQ_COEFFS_PER_BAND

    /** The unity filter — a skipped (Nyquist) band or an idle EQ is this. */
    val IDENTITY = floatArrayOf(1f, 0f, 0f, 0f, 0f)

    /** True when every band sits at 0 dB — the processor may copy bytes. */
    fun isAllZero(eqDbX10: IntArray): Boolean = eqDbX10.all { it == Tunables.eqDefaultDbX10 }

    /**
     * Writes the normalised coefficients of [band] at [dbX10] into [out] at
     * [offset]. Returns false — and writes [IDENTITY] — when the band must be
     * skipped: its frequency reaches [Tunables.eqNyquistFactor] of the track
     * sample rate (the task's Nyquist guard), so the coefficients would be
     * meaningless and the band passes through untouched.
     */
    fun coeffsInto(
        out: FloatArray,
        offset: Int,
        band: Int,
        dbX10: Int,
        sampleRate: Int,
    ): Boolean {
        val freqHz = Tunables.eqBandFreqsHz[band]
        if (freqHz >= Tunables.eqNyquistFactor * sampleRate) {
            System.arraycopy(IDENTITY, 0, out, offset, COEFFS_PER_BAND)
            return false
        }
        // A = 10^(dBgain/40) — dBgain in dB, the x10 tenths converted here.
        val a = DB_BASE.pow(dbX10.toDouble() / Tunables.gainDbX10PerDb / EQ_A_DIVISOR)
        val w0 = TWO * PI * freqHz / sampleRate
        val cosW = cos(w0)
        val sinW = sin(w0)
        val sqrtA = sqrt(a)
        var b0: Double
        var b1: Double
        var b2: Double
        var a0: Double
        var a1: Double
        var a2: Double
        when (band) {
            0 -> {
                // lowShelf, S case with S = 1: the (A + 1/A)(1/S − 1) + 2 term
                // collapses to 2 under the square root.
                val alpha = sinW / TWO * sqrt(TWO)
                b0 = a * ((a + 1) - (a - 1) * cosW + TWO * sqrtA * alpha)
                b1 = TWO * a * ((a - 1) - (a + 1) * cosW)
                b2 = a * ((a + 1) - (a - 1) * cosW - TWO * sqrtA * alpha)
                a0 = (a + 1) + (a - 1) * cosW + TWO * sqrtA * alpha
                a1 = -TWO * ((a - 1) + (a + 1) * cosW)
                a2 = (a + 1) + (a - 1) * cosW - TWO * sqrtA * alpha
            }

            Tunables.eqBandCount - 1 -> {
                // highShelf, S case with S = 1 — same α as the low shelf.
                val alpha = sinW / TWO * sqrt(TWO)
                b0 = a * ((a + 1) + (a - 1) * cosW + TWO * sqrtA * alpha)
                b1 = -TWO * a * ((a - 1) + (a + 1) * cosW)
                b2 = a * ((a + 1) + (a - 1) * cosW - TWO * sqrtA * alpha)
                a0 = (a + 1) - (a - 1) * cosW + TWO * sqrtA * alpha
                a1 = TWO * ((a - 1) - (a + 1) * cosW)
                a2 = (a + 1) - (a - 1) * cosW - TWO * sqrtA * alpha
            }

            else -> {
                // peakingEQ, Q case: α = sin ω0 / (2Q), Q = 0.9 (the task).
                val alpha = sinW / (TWO * Tunables.eqPeakingQ)
                b0 = 1.0 + alpha * a
                b1 = -TWO * cosW
                b2 = 1.0 - alpha * a
                a0 = 1.0 + alpha / a
                a1 = -TWO * cosW
                a2 = 1.0 - alpha / a
            }
        }
        // Normalise by a0 (cookbook Direct Form 1) — a0 is never 0 for a stable
        // shelf/peaking filter, and 0 dB makes numerator == denominator
        // coefficient-for-coefficient (the unity filter).
        val norm = doubleArrayOf(b0 / a0, b1 / a0, b2 / a0, a1 / a0, a2 / a0)
        for (k in 0 until COEFFS_PER_BAND) {
            out[offset + k] = norm[k].toFloat()
        }
        return true
    }

    /** A fresh band's coefficient block — all five IDENTITY entries. */
    fun identityBlock(out: FloatArray, offset: Int) {
        System.arraycopy(IDENTITY, 0, out, offset, COEFFS_PER_BAND)
    }

    /** Linear blend prev → next at [t] (the ≤1-buffer coefficient morph). */
    fun lerpBlock(out: FloatArray, offset: Int, prev: FloatArray, next: FloatArray, t: Float) {
        for (k in 0 until COEFFS_PER_BAND) {
            out[offset + k] = prev[offset + k] + (next[offset + k] - prev[offset + k]) * t
        }
    }
}

/**
 * One band's Direct Form 1 state (the cookbook's eq. «direct-form-1»:
 * y[n] = (b0/a0)x[n] + (b1/a0)x[n−1] + (b2/a0)x[n−2] − (a1/a0)y[n−1] −
 * (a2/a0)y[n−2], coefficients already normalised). Float samples — the task's
 * «расчёт в float»; saturation happens once per sample at the processor exit.
 */
class EqBiquadState {

    private var x1 = 0f
    private var x2 = 0f
    private var y1 = 0f
    private var y2 = 0f

    /** Runs one sample through the band with the coefficients at [offset]. */
    fun process(x: Float, coeffs: FloatArray, offset: Int): Float {
        val y = coeffs[offset] * x +
            coeffs[offset + 1] * x1 +
            coeffs[offset + COEFF_B2] * x2 -
            coeffs[offset + COEFF_A1] * y1 -
            coeffs[offset + COEFF_A2] * y2
        x2 = x1
        x1 = x
        y2 = y1
        y1 = y
        return y
    }

    /** Drops the history (stream reconfigure / flush). */
    fun reset() {
        x1 = 0f
        x2 = 0f
        y1 = 0f
        y2 = 0f
    }
}