package io.github.alexolvin.partypad.domain

import io.github.alexolvin.partypad.config.Tunables
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * Waveform ↔ time mapping for the clip editor (U2): scale (pxPerMs in dp
 * space), horizontal scroll, snap to [Tunables.waveformSnapMs] (0.1 s) and the
 * Start/End/minClip bounds ([Tunables.minClipMs], same source as
 * [ClipValidator]). Pure Kotlin (gates G11/G1); the JVM test U2-3 verifies
 * x ↔ ms at arbitrary scales/scrolls and every constraint, 0 mismatches.
 *
 * Scale bounds (U2): minimum = whole track fits the window
 * (`widthDp / durationMs`); maximum = the snap step spans
 * [Tunables.waveformMaxZoomDp] (`waveformMaxZoomDp / waveformSnapMs`).
 */
object WaveformGeometry {

    /** Visible window: width in dp, track duration, scale, left edge in ms. */
    data class Viewport(
        val widthDp: Double,
        val durationMs: Long,
        val pxPerMs: Double,
        val scrollMs: Double,
    )

    fun msToPx(vp: Viewport, ms: Long): Double = (ms - vp.scrollMs) * vp.pxPerMs

    fun pxToMs(vp: Viewport, px: Double): Double = px / vp.pxPerMs + vp.scrollMs

    /** Nearest snap-step multiple (0.1 s grid), ties rounded up. */
    fun snapMs(ms: Long): Long =
        floor(ms.toDouble() / Tunables.waveformSnapMs +
            Tunables.waveformSnapTieBias).toLong() * Tunables.waveformSnapMs

    /** pxPerMs ceiling: snap step spans [Tunables.waveformMaxZoomDp] at max zoom. */
    fun maxPxPerMs(): Double = Tunables.waveformMaxZoomDp / Tunables.waveformSnapMs

    /** pxPerMs floor: the whole track fits the window at min zoom. */
    fun minPxPerMs(vp: Viewport): Double = vp.widthDp / vp.durationMs

    fun clampScale(pxPerMs: Double, vp: Viewport): Double =
        pxPerMs.coerceIn(min(minPxPerMs(vp), maxPxPerMs()), max(minPxPerMs(vp), maxPxPerMs()))

    /** Keep the scroll so the window stays inside [0, duration]. */
    fun clampScroll(vp: Viewport): Double {
        val windowMs = vp.widthDp / vp.pxPerMs
        val hi = max(vp.durationMs.toDouble() - windowMs, 0.0)
        return vp.scrollMs.coerceIn(0.0, hi)
    }

    /** Start handle: snapped, inside [0, end - minClip] (or duration bound). */
    fun clampStart(ms: Long, endMs: Long?, durationMs: Long?): Long {
        val hi = when {
            endMs != null -> endMs - Tunables.minClipMs
            durationMs != null -> durationMs - Tunables.minClipMs
            else -> Long.MAX_VALUE
        }
        val target = max(snapMs(ms), 0L)
        return if (target > hi) max(hi, 0L) else target
    }

    /** End handle: snapped, inside [start + minClip, duration]. */
    fun clampEnd(ms: Long, startMs: Long, durationMs: Long?): Long {
        val lo = startMs + Tunables.minClipMs
        val hi = durationMs ?: Long.MAX_VALUE
        val target = max(snapMs(ms), lo)
        return if (target > hi) max(hi, lo) else target
    }

    /** Playhead: inside [startMs, endMs], not snapped (tracks the player). */
    fun clampPlayhead(ms: Long, startMs: Long, endMs: Long): Long =
        ms.coerceIn(startMs, max(endMs, startMs))

    /**
     * Playhead during preview playback (U2-6): the engine publishes
     * `progress = playerPosition / clipLength` (0..1), so the playhead in ms is
     * `start + progress * (end - start)`. Pure Kotlin for the JVM test.
     */
    fun playheadFromProgress(startMs: Long, endMs: Long, progress: Float): Long =
        startMs + (progress * (endMs - startMs)).toLong()

    // --- Auto-scale window (WP4 §3a.1) ---------------------------------------

    /**
     * Window length for the auto-scale: twice the segment, never shorter than
     * [Tunables.waveformMinWindowMs] and never longer than the track (a window
     * of the track length = the whole track shown, which is what the min-zoom
     * floor gives anyway).
     */
    fun autoWindowMs(segmentMs: Long, durationMs: Long): Double =
        max(Tunables.waveformAutoWindowFactor * segmentMs, Tunables.waveformMinWindowMs.toDouble())
            .coerceAtMost(durationMs.toDouble())

    /** Scale at which [autoWindowMs] spans the window width, clamped like any
     *  other scale ([clampScale]): the floor of the clamp is the whole track. */
    fun autoPxPerMs(vp: Viewport, windowMs: Double): Double =
        clampScale(vp.widthDp / windowMs, vp)

    /** Left edge of the auto-scale window: the segment centred inside it,
     *  clamped to [0, duration − window] so the window never leaves the track. */
    fun autoScrollMs(vp: Viewport, startMs: Long, segmentMs: Long): Double {
        val windowMs = autoWindowMs(segmentMs, vp.durationMs)
        val centre = startMs + segmentMs / Tunables.halfDivisor
        val hi = max(vp.durationMs.toDouble() - windowMs, 0.0)
        return (centre - windowMs / Tunables.halfDivisor).coerceIn(0.0, hi)
    }

    /**
     * Window left edge while a handle is dragged inside the edge band (§3a.3):
     * the window shifts in [direction] (−1 left / +1 right) at 1 s of scroll per
     * 100 ms of hold time ([Tunables.waveformEdgeShiftFactor]), measured from
     * [baseScrollMs] captured at drag start, clamped to the track.
     */
    fun edgeShiftScroll(
        vp: Viewport,
        baseScrollMs: Double,
        direction: Int,
        heldMs: Long,
    ): Double = clampScroll(
        vp.copy(scrollMs = baseScrollMs + direction * heldMs * Tunables.waveformEdgeShiftFactor),
    )
}