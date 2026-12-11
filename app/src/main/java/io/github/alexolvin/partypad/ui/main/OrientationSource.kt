package io.github.alexolvin.partypad.ui.main

import android.content.Context
import android.view.OrientationEventListener
import io.github.alexolvin.partypad.Diagnostics
import io.github.alexolvin.partypad.config.Tunables
import kotlin.math.abs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The sensor-angle → content-angle contract (WP4 §1.3): the raw
 * [OrientationEventListener] azimuth snaps to the nearest multiple of
 * [Tunables.rotationStepDeg], then the CONTENT angle is the mirror of that raw
 * sector, because a device rotated CW by `o` must show its content rotated CCW
 * by `o` to stay readable ("letters' top toward the sky"):
 *
 * | device position | raw azimuth o | content angle |
 * |---|---|---|
 * | portrait        | 0   | 0   |
 * | CW 90 (top right)  | 90  | 270 (= −90) |
 * | 180              | 180 | 180 |
 * | CCW 90 (top left)  | 270 | 90  (= +90) |
 *
 * Pure functions so the debug source (src/debug) and the JVM contract test run
 * the exact production mapping.
 */
object OrientationSnap {

    /** Snap a raw azimuth to the nearest legal sensor sector multiple. */
    fun snapRaw(raw: Int): Int {
        val step = Tunables.rotationStepDeg.toInt()
        val full = Tunables.orientationFullDeg
        return ((raw + Tunables.orientationHalfSectorDeg) / step) * step % full
    }

    /** The content angle for a (already snapped) raw sensor sector. */
    fun contentFromRaw(raw: Int): Int =
        (Tunables.orientationFullDeg - snapRaw(raw)) % Tunables.orientationFullDeg
}

/**
 * Supplies the current content-rotation angle (degrees, ∈ {0,90,180,270}) for the
 * participant grid (3.1, D3). The grid layout is fixed on screen; only each tile's
 * *content* rotates to this angle so it stays readable to the viewer.
 *
 * Production uses the device orientation sensor ([SensorOrientationSource]); the
 * androidTest harness swaps in a fake via `TestAppContainer` so the instrumented
 * tests can drive the angle deterministically (T-P2-1/2); a debug build swaps in
 * the injectable [io.github.alexolvin.partypad.debug.DebugOrientationSource] via
 * [OrientationSourceProvider] (WP4 §1.2).
 */
interface OrientationSource {
    /** The current content angle, updated as the orientation changes. */
    val angle: StateFlow<Int>

    /** Start listening (prod: enable the sensor; fake: no-op). */
    fun enable() {}

    /** Stop listening (prod: disable the sensor; fake: no-op). */
    fun disable() {}
}

/**
 * Production [OrientationSource] backed by [OrientationEventListener] (D3). The raw
 * sensor angle snaps to the nearest legal sector ([OrientationSnap.snapRaw]) and
 * maps to the mirrored content angle ([OrientationSnap.contentFromRaw]); a
 * hysteresis band ([Tunables.orientationHysteresisDeg]) around the sector
 * boundaries prevents jitter, and `ORIENTATION_UNKNOWN` (phone flat) keeps the
 * last value (3.1). Hysteresis lives in RAW space (the sensor's own axis); the
 * content angle is derived from the accepted raw sector only.
 */
class SensorOrientationSource(context: Context) : OrientationSource {

    private val _angle = MutableStateFlow(0)
    override val angle: StateFlow<Int> = _angle.asStateFlow()
    private var enabled = false

    /** Last accepted raw sensor sector; null until the first reading. */
    private var lastRaw: Int? = null

    private val listener = object : OrientationEventListener(context) {
        override fun onOrientationChanged(o: Int) {
            if (o == ORIENTATION_UNKNOWN) return
            val cur = lastRaw
            // Nearest legal sensor sector to the raw reading (snap on half-sector
            // boundaries), then the mirrored content angle (WP4 §1.3 contract).
            val candidateRaw = OrientationSnap.snapRaw(o)
            if (cur == null) {
                lastRaw = candidateRaw
                val content = OrientationSnap.contentFromRaw(candidateRaw)
                Diagnostics.log("orient sensor first raw=$o snap=$candidateRaw content=$content")
                _angle.value = content
                return
            }
            if (candidateRaw == cur) return
            // Hysteresis: only switch once o has crossed the sector midpoint toward
            // `candidate` by at least the hysteresis band (avoids jitter at boundaries).
            val dist = signedDist(cur, o, Tunables.orientationFullDeg)
            val towardCandidate = signedDist(cur, candidateRaw, Tunables.orientationFullDeg)
            if (dist * towardCandidate > 0 &&
                abs(dist) >=
                    Tunables.orientationHalfSectorDeg + Tunables.orientationHysteresisDeg.toInt()
            ) {
                lastRaw = candidateRaw
                val content = OrientationSnap.contentFromRaw(candidateRaw)
                Diagnostics.log("orient sensor switch raw=$o snap=$candidateRaw content=$content")
                _angle.value = content
            }
        }
    }

    override fun enable() {
        if (!enabled) {
            listener.enable()
            enabled = true
        }
    }

    override fun disable() {
        if (enabled) {
            listener.disable()
            enabled = false
        }
    }

    /** Signed shortest angular distance from `from` to `to`, in (-full/2, full/2]. */
    private fun signedDist(from: Int, to: Int, full: Int): Int {
        var d = (to - from + full) % full
        if (d > full / Tunables.halfDivisor) d -= full
        return d
    }
}