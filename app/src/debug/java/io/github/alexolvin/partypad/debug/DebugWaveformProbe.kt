package io.github.alexolvin.partypad.debug

import io.github.alexolvin.partypad.ui.editor.WaveformWindowProbe

/**
 * Records the live waveform window (WP4 §3a) for the instrumented T-UX5-3a
 * checks: the window is drawn inside the canvas, so the test reads the scroll
 * and scale here instead of the layout tree. Installed by [DebugInitProvider];
 * preview/release never reference this class (gate G6).
 */
object DebugWaveformProbe {
    var scrollMs: Double = 0.0
        private set
    var pxPerMs: Double = 0.0
        private set
    var updates: Int = 0
        private set

    fun install() {
        WaveformWindowProbe.sink = { scroll, px ->
            scrollMs = scroll
            pxPerMs = px
            updates++
        }
    }

    fun reset() {
        scrollMs = 0.0
        pxPerMs = 0.0
        updates = 0
    }
}