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
}