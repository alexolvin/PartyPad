package io.github.alexolvin.partypad

import io.github.alexolvin.partypad.config.Tunables
import io.github.alexolvin.partypad.domain.WaveformGeometry
import io.github.alexolvin.partypad.domain.WaveformGeometry.Viewport
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * U2-3 (TZ addendum UX1): x ↔ ms at arbitrary scales and scrolls, snap to
 * 0.1 s, and the Start/End/minClip constraints — case table, 0 mismatches.
 */
class WaveformGeometryTest {

    private fun vp(widthDp: Double, durationMs: Long, pxPerMs: Double, scrollMs: Double) =
        Viewport(widthDp, durationMs, pxPerMs, scrollMs)

    @Test
    fun snapMsCaseTable() {
        val snap = Tunables.waveformSnapMs.toLong()
        val cases = mapOf(
            0L to 0L,
            49L to 0L,
            50L to snap,
            149L to snap,
            150L to 2 * snap,
            1050L to 11 * snap,
            1234L to 12 * snap,
            -40L to 0L,
        )
        cases.forEach { (input, expected) ->
            assertEquals("snapMs($input)", expected, WaveformGeometry.snapMs(input))
        }
    }

    @Test
    fun msPxRoundTripWholeTrackScale() {
        val view = vp(360.0, 300_000L, 0.0012, 0.0)
        assertEquals(120.0, WaveformGeometry.msToPx(view, 100_000L), 1e-6)
        assertEquals(100_000.0, WaveformGeometry.pxToMs(view, 120.0), 1e-6)
    }

    @Test
    fun msPxRoundTripZoomedAndScrolled() {
        val view = vp(360.0, 300_000L, 0.08, 50_000.0)
        assertEquals(64.0, WaveformGeometry.msToPx(view, 50_800L), 1e-6)
        assertEquals(50_800.0, WaveformGeometry.pxToMs(view, 64.0), 1e-6)
        assertEquals(0.0, WaveformGeometry.msToPx(view, 50_000L), 1e-6)
    }

    @Test
    fun clampScaleBounds() {
        val longTrack = vp(360.0, 300_000L, 0.0012, 0.0)
        val floor = WaveformGeometry.minPxPerMs(longTrack)
        val ceiling = WaveformGeometry.maxPxPerMs()
        assertEquals(360.0 / 300_000L, floor, 1e-9)
        assertEquals(8.0 / Tunables.waveformSnapMs, ceiling, 1e-9)
        assertEquals(floor, WaveformGeometry.clampScale(0.0001, longTrack), 1e-9)
        assertEquals(ceiling, WaveformGeometry.clampScale(0.5, longTrack), 1e-9)
        assertEquals(0.002, WaveformGeometry.clampScale(0.002, longTrack), 1e-9)
    }

    @Test
    fun clampScrollKeepsWindowInsideTrack() {
        val view = vp(360.0, 300_000L, 0.08, 0.0) // window = 4500 ms
        assertEquals(0.0, WaveformGeometry.clampScroll(vp(360.0, 300_000L, 0.08, -10.0)), 1e-9)
        assertEquals(100_000.0, WaveformGeometry.clampScroll(vp(360.0, 300_000L, 0.08, 100_000.0)), 1e-9)
        assertEquals(
            300_000.0 - 4_500.0,
            WaveformGeometry.clampScroll(vp(360.0, 300_000L, 0.08, 999_999.0)),
            1e-9,
        )
        assertEquals(view.scrollMs, WaveformGeometry.clampScroll(view), 1e-9)
    }

    @Test
    fun clampStartRespectsEndAndMinClip() {
        val end = 10_000L
        assertEquals(5_000L, WaveformGeometry.clampStart(5_049L, end, null))
        assertEquals(end - Tunables.minClipMs, WaveformGeometry.clampStart(9_500L, end, null))
        assertEquals(0L, WaveformGeometry.clampStart(-100L, end, null))
        val duration = 60_000L
        assertEquals(
            duration - Tunables.minClipMs,
            WaveformGeometry.clampStart(59_500L, null, duration),
        )
        assertEquals(Tunables.waveformSnapMs.toLong(), WaveformGeometry.clampStart(50L, null, null))
    }

    @Test
    fun clampEndRespectsStartMinClipAndDuration() {
        val start = 1_000L
        assertEquals(start + Tunables.minClipMs, WaveformGeometry.clampEnd(1_500L, start, null))
        assertEquals(10_000L, WaveformGeometry.clampEnd(10_500L, start, 10_000L))
        assertEquals(10_000L, WaveformGeometry.clampEnd(20_000L, start, 10_000L))
        assertEquals(7_700L, WaveformGeometry.clampEnd(7_749L, 6_000L, null))
    }

    @Test
    fun clampPlayheadStaysInsideSelection() {
        assertEquals(5_000L, WaveformGeometry.clampPlayhead(4_000L, 5_000L, 8_000L))
        assertEquals(8_000L, WaveformGeometry.clampPlayhead(9_000L, 5_000L, 8_000L))
        assertEquals(6_500L, WaveformGeometry.clampPlayhead(6_500L, 5_000L, 8_000L))
    }

    /** U2-6 mapping: the engine's progress (position / clip length) → playhead ms. */
    @Test
    fun playheadFromProgressMapsClipFraction() {
        val start = 10_500L
        val end = 20_500L
        assertEquals(start, WaveformGeometry.playheadFromProgress(start, end, 0f))
        assertEquals(end, WaveformGeometry.playheadFromProgress(start, end, 1f))
        assertEquals(15_500L, WaveformGeometry.playheadFromProgress(start, end, 0.5f))
        assertEquals(13_000L, WaveformGeometry.playheadFromProgress(start, end, 0.25f))
        assertEquals(18_000L, WaveformGeometry.playheadFromProgress(start, end, 0.75f))
    }

    /** WP4 §3a.1: window length = 2× the segment, floor 2 s, capped by the track. */
    @Test
    fun autoWindowScalesSegmentWithFloorAndCap() {
        val dur = 225_000L // 3:45 — the T-UX5-3a track
        assertEquals(10_000.0, WaveformGeometry.autoWindowMs(5_000L, dur), 1e-9)
        assertEquals(
            Tunables.waveformMinWindowMs.toDouble(),
            WaveformGeometry.autoWindowMs(500L, dur),
            1e-9,
        )
        assertEquals(
            Tunables.waveformMinWindowMs.toDouble(),
            WaveformGeometry.autoWindowMs(1_000L, dur),
            1e-9,
        )
        assertEquals(dur.toDouble(), WaveformGeometry.autoWindowMs(120_000L, dur), 1e-9)
        assertEquals(dur.toDouble(), WaveformGeometry.autoWindowMs(300_000L, dur), 1e-9)
    }

    /** WP4 §3a.1 / T-UX5-3a: a 5 s segment in 3:45 fills half the wave width. */
    @Test
    fun autoWindowCentersSegmentAtHalfWidth() {
        val dur = 225_000L
        val width = 360.0
        val vp0 = vp(width, dur, WaveformGeometry.minPxPerMs(vp(width, dur, 0.0, 0.0)), 0.0)
        val window = WaveformGeometry.autoWindowMs(5_000L, dur)
        val px = WaveformGeometry.autoPxPerMs(vp0, window)
        val view = vp0.copy(
            pxPerMs = px,
            scrollMs = WaveformGeometry.autoScrollMs(vp0, 100_000L, 5_000L),
        )
        assertEquals(window, view.widthDp / view.pxPerMs, 1e-6)
        val segPx = WaveformGeometry.msToPx(view, 105_000L) - WaveformGeometry.msToPx(view, 100_000L)
        assertEquals(0.5, segPx / view.widthDp, 1e-3)
        // Centred segment: its start sits a quarter of the window from the left.
        assertEquals(view.widthDp / 4.0, WaveformGeometry.msToPx(view, 100_000L), 1e-6)
    }

    /** WP4 §3a.1: a segment of at least half the track shows the whole track. */
    @Test
    fun halfTrackSegmentShowsWholeTrack() {
        val dur = 225_000L
        val vp0 = vp(360.0, dur, WaveformGeometry.minPxPerMs(vp(360.0, dur, 0.0, 0.0)), 0.0)
        val window = WaveformGeometry.autoWindowMs(dur / 2, dur)
        val px = WaveformGeometry.autoPxPerMs(vp0, window)
        val view = vp0.copy(
            pxPerMs = px,
            scrollMs = WaveformGeometry.autoScrollMs(vp0, 10_000L, dur / 2),
        )
        assertEquals(WaveformGeometry.minPxPerMs(vp0), px, 1e-9)
        assertEquals(0.0, view.scrollMs, 1e-9)
        assertEquals(dur.toDouble(), view.widthDp / view.pxPerMs, 1e-6)
    }

    /** WP4 §3a.1: the auto-scale window near the track ends stays inside it. */
    @Test
    fun autoScrollClampsToTrack() {
        val dur = 225_000L
        val vp0 = vp(360.0, dur, WaveformGeometry.minPxPerMs(vp(360.0, dur, 0.0, 0.0)), 0.0)
        val window = WaveformGeometry.autoWindowMs(5_000L, dur)
        assertEquals(
            dur.toDouble() - window,
            WaveformGeometry.autoScrollMs(vp0, 220_000L, 5_000L),
            1e-6,
        )
        assertEquals(0.0, WaveformGeometry.autoScrollMs(vp0, 0L, 1_000L), 1e-6)
    }

    /** WP4 §3a.3: edge drag pans the window at 1 s per 100 ms, clamped to track. */
    @Test
    fun edgeShiftScrollPansAtTenTimesAndClamps() {
        val view = vp(360.0, 300_000L, 0.08, 50_000.0) // window = 4500 ms
        assertEquals(47_000.0, WaveformGeometry.edgeShiftScroll(view, 50_000.0, -1, 300L), 1e-6)
        assertEquals(52_000.0, WaveformGeometry.edgeShiftScroll(view, 50_000.0, 1, 200L), 1e-6)
        assertEquals(0.0, WaveformGeometry.edgeShiftScroll(view, 100.0, -1, 5_000L), 1e-6)
        assertEquals(
            300_000.0 - 4_500.0,
            WaveformGeometry.edgeShiftScroll(view, 290_000.0, 1, 5_000L),
            1e-6,
        )
    }
}