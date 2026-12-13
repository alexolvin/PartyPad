package io.github.alexolvin.partypad.domain

import io.github.alexolvin.partypad.config.Tunables
import kotlin.math.abs

/**
 * UX7 §3: the volume regulator's zero-snap. Inside ±[Tunables.gainZeroZoneDbX10]
 * (±0.5 dB) the slider value snaps to 0 dB; outside the zone it passes through.
 * The haptic tick on ENTERING the zone is UI-side (the editor tracks the
 * previous zone state); this object is the pure rule so the JVM test pins it.
 *
 * Pure Kotlin — no android.* (gate G11); constants from [Tunables] (gate G1).
 */
object GainSnap {

    /** True when [dbX10] lies inside the zero-snap zone (edges included). */
    fun inZeroZone(dbX10: Int): Boolean = abs(dbX10) <= Tunables.gainZeroZoneDbX10

    /** [dbX10] snapped: 0 dB inside the zone, the raw value outside. */
    fun snapDbX10(dbX10: Int): Int =
        if (inZeroZone(dbX10)) Tunables.gainDefaultDbX10 else dbX10
}