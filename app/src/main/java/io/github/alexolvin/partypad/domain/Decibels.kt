package io.github.alexolvin.partypad.domain

import io.github.alexolvin.partypad.config.StandardConstants
import kotlin.math.pow

/**
 * Pure decibel <-> amplitude math (no `android.*`, gate G11).
 *
 * The single place the app turns a dB amplitude value into a linear gain
 * (and would turn a power dB value into a linear ratio). The dB factors are the
 * standard-definition constants in [StandardConstants], not literals (gate G1).
 */
object Decibels {

    /**
     * Convert a dB **amplitude** value to a linear gain: `10^(db / 20)`.
     * `0 dB` -> `1.0`, `+6 dB` -> `2.0`, `-60 dB` -> `0.001`.
     */
    fun amplitudeFromDb(db: Double): Double =
        StandardConstants.POWER_DB_FACTOR.pow(db / StandardConstants.AMPLITUDE_DB_FACTOR)
}
