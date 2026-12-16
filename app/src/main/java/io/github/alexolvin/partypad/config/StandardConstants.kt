package io.github.alexolvin.partypad.config

/**
 * Mathematical / standard constants that are definitions rather than app
 * "tunables". Kept out of [Tunables] (which is app-behaviour) and, by the same
 * rule G1 applies to `config/`, exempt from the "no numeric literal" gate that
 * covers `domain/`, `audio/`, `media/`, `ui/`.
 *
 * Each constant cites the standard it encodes so it is never mistaken for a
 * behaviour knob.
 */
object StandardConstants {

    /**
     * Factor for dB of an AMPLITUDE: `L_dB = 20 * log10(x)`, so the linear value
     * is `10^(L_dB / 20)`.
     * Source: decibel definition, amplitude form —
     * https://en.wikipedia.org/wiki/Decibel
     */
    const val AMPLITUDE_DB_FACTOR = 20.0

    /**
     * Factor for dB of a POWER / energy: `L_dB = 10 * log10(x)`. Used where the
     * quantity is a power or an energy ratio.
     * Source: decibel definition, power form —
     * https://en.wikipedia.org/wiki/Decibel
     */
    const val POWER_DB_FACTOR = 10.0

    /** Base of the dB-to-linear conversion (`10^(dB/20)` for amplitude). */
    const val DB_BASE = 10.0

    /** Full-scale amplitude of PCM 16-bit (sample-peak dBFS reference). */
    const val PCM16_FULL_SCALE = 32768.0

    /** Milliseconds per second — the ms→s divisor of whole-second displays. */
    const val MS_PER_SECOND = 1000L

    // ---- RBJ Audio EQ Cookbook (W3C) constants ------------------------------------
    // Source: https://www.w3.org/TR/audio-eq-cookbook/ (Bristow-Johnson).
    // These are formula-internal definitions, not app tunables.

    /** EQ: divisor for the dB-to-A conversion — `A = 10^(dBgain / EQ_A_DIVISOR)`. */
    const val EQ_A_DIVISOR = 40.0

    /** The number two as Double — ω₀ = 2π·f₀/Fs, 2√A·α, −2cos ω₀, etc. */
    const val TWO = 2.0

    /** Coefficient morph: half-step interpolation weight (t = (f + MORPH_HALF) / N). */
    const val MORPH_HALF = 0.5f

    /** General-purpose half as Float — centre / radius computations in UI. */
    const val HALF_F = 0.5f

    /** Bytes per sample for 32-bit float PCM. */
    const val BYTES_PER_SAMPLE_FLOAT = 4

    /** Bytes per sample for 16-bit PCM. */
    const val BYTES_PER_SAMPLE_PCM16 = 2

    /** EQ: five normalised coefficients per band (b0, b1, b2, a1, a2). */
    const val EQ_COEFFS_PER_BAND = 5

    /** Coefficient block layout — offset of b2 (third coefficient). */
    const val COEFF_B2 = 2

    /** Coefficient block layout — offset of a1 (fourth coefficient). */
    const val COEFF_A1 = 3

    /** Coefficient block layout — offset of a2 (fifth coefficient). */
    const val COEFF_A2 = 4

    // ---- android.graphics.Color int layout (BG2 §2) -------------------------------

    /** The RGB part of the 0xAARRGGBB int layout (the alpha mask removed). */
    const val RGB_MASK = 0xFFFFFF

    /** The 8-bit channel span as Float (255f) — the 0..1 normalisation divisor
     *  of the android.graphics.Color int layout. */
    const val BYTE_SPAN_F = 255f

    /** Layout of the android.graphics.Color.colorToHSV output array (H, S, V). */
    const val HSV_INDEX_H = 0
    const val HSV_INDEX_S = 1
    const val HSV_INDEX_V = 2

    /** A full hue turn in degrees — the HSV colour model spans 0..360. */
    const val HUE_FULL_TURN_DEGREES = 360f
}