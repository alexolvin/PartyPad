package io.github.alexolvin.partypad.domain

/**
 * The fade-out curve (3.5, D7), as a pure function — no `android.*` (gate G11).
 *
 * The gain is linear in dB from `0` down to [floorDb] over the duration, and the
 * linear volume is the amplitude form of dB ([Decibels.amplitudeFromDb]). The
 * curve is computed from a monotonic elapsed time, not a tick counter (D7), so the
 * result depends only on `elapsed` / `duration` / `floorDb` — which is what makes
 * it unit-testable on the JVM.
 *
 * `t` is the time elapsed since the fade started; all three arguments use the same
 * time unit (the caller uses milliseconds).
 */
object FadeCurve {

    /**
     * Linear dB ramp from `startDb` down to `floorDb` over `duration`, as a
     * [0..1] volume. `duration <= 0` jumps straight to the floor.
     */
    fun volumeRamp(
        elapsed: Double,
        duration: Double,
        startDb: Double,
        floorDb: Double,
    ): Double {
        val gainDb =
            if (duration <= 0.0) floorDb
            else startDb + (floorDb - startDb) * (elapsed / duration)
        return Decibels.amplitudeFromDb(gainDb)
    }

    /**
     * Linear [0..1] volume at `elapsed` of a fade-out lasting `duration` that
     * starts at 0 dB and ends at `floorDb` dB. `volumeAt(0) = 1.0`,
     * `volumeAt(duration) = 10^(floorDb / 20)`, and it is monotonically
     * non-increasing in `elapsed`.
     */
    fun volumeAt(elapsed: Double, duration: Double, floorDb: Double): Double =
        volumeRamp(elapsed, duration, 0.0, floorDb)

    /**
     * Fade-in mirror of [volumeAt] (UX3 §1.1): linear in dB from `floorDb` up to
     * 0 dB over `duration`. `volumeAtRampIn(0) = 10^(floorDb / 20)`,
     * `volumeAtRampIn(duration) = 1.0`; a 0 duration is volume 1.0 from the
     * first sample.
     */
    fun volumeAtRampIn(elapsed: Double, duration: Double, floorDb: Double): Double =
        volumeRamp(elapsed, duration, floorDb, 0.0)

    /**
     * Re-tap during a fade-in (UX3 §1.1): the fade-out starts at the current
     * level `currentDb` and lasts `duration * (currentDb - floorDb) / (0 -
     * floorDb)` — the share of the full dB swing that is left to travel down.
     */
    fun retapFadeDurationMs(
        duration: Double,
        currentDb: Double,
        floorDb: Double,
    ): Double = duration * (currentDb - floorDb) / (0.0 - floorDb)

    /** `true` once the fade has reached its floor (the engine then stops the player). */
    fun isComplete(elapsed: Double, duration: Double): Boolean = elapsed >= duration
}
