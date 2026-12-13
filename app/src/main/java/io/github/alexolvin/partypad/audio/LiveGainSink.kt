package io.github.alexolvin.partypad.audio

/**
 * UX7 §4.6: live volume — a renderers factory exposes the tile-gain processor
 * it built so [PlaybackEngine] can change the gain WHILE a clip plays (the
 * editor slider during the preview) without rebuilding the player. Both
 * [TileRenderersFactory] (release/preview) and the debug capture factory
 * implement it; the engine holds the INTERFACE, so release never references a
 * debug class (gate G6).
 */
interface LiveGainSink {

    /**
     * Point the active clip's gain at [gainDbX10] (tenths of dB); the new
     * factor applies from the next PCM buffer. No-op while no player is alive
     * (the engine checks its sink reference before calling).
     */
    fun setGainDbX10(gainDbX10: Int)

    /** The current target (tenths of dB) — diagnostics and the §4.6 check. */
    val liveGainDbX10: Int
}