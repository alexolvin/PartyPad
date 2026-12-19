package io.github.alexolvin.partypad.audio

/**
 * UX12 §2 / EQ2: live equalizer — the sibling of [LiveGainSink] for the seven-band EQ:
 * the renderers factory exposes the [TileEqProcessor] it built so
 * [io.github.alexolvin.partypad.audio.PlaybackEngine] can retarget the bands
 * WHILE a clip plays (the editor sliders during the preview) without rebuilding
 * the player — the same path UX7 §4.6 / UX8 §2 use for the volume. The engine
 * holds the INTERFACE, so release never references a debug class (gate G6).
 */
interface LiveEqSink {

    /**
     * Point the active clip's equalizer at [eqDbX10] (one value per band in
     * tenths of dB, band order = [io.github.alexolvin.partypad.config.Tunables.eqBandFreqsHz]);
     * the coefficients morph to the new target within one PCM buffer (no
     * clicks). No-op while no player is alive (the engine checks its sink
     * reference before calling).
     */
    fun setEqDbX10(eqDbX10: IntArray)

    /** The current target (per band) — diagnostics and the §4.6-style check. */
    val liveEqDbX10: IntArray
}