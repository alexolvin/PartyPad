package io.github.alexolvin.partypad.ui.editor

/**
 * Debug-only readback seams for the waveform window (WP4 §3a), same pattern as
 * [io.github.alexolvin.partypad.ui.main.OrientationSourceProvider]: the main
 * sources hold nullable hooks, `src/debug` installs them, preview/release keep
 * them null (gate G6). The instrumented T-UX5-3a checks read the live window
 * (scroll + scale) here — the canvas draws the window, no layout node exposes it.
 */
object WaveformWindowProbe {
    /** Called on every viewport change with the live scroll/scale; null in prod. */
    var sink: ((scrollMs: Double, pxPerMs: Double) -> Unit)? = null
}