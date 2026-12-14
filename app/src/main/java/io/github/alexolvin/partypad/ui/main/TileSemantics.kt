package io.github.alexolvin.partypad.ui.main

import androidx.compose.ui.semantics.SemanticsPropertyKey

/**
 * Custom semantics properties exposed on grid tiles so the instrumented P2 tests
 * (same module) can read them:
 *  - [contentAngle]: the current content-rotation angle of the tile (3.1, D3) — T-P2-2.
 *  - [nameOverflows]: whether the tile name's TextLayoutResult reports visual overflow
 *    (auto-fit must keep this false) — T-P2-3.
 */
object TileSemantics {
    val contentAngle = SemanticsPropertyKey<Int>("tile.contentAngle")
    val nameOverflows = SemanticsPropertyKey<Boolean>("tile.nameOverflows")

    // P6 animation sync (3.6, T-P6-1/2): the tile reports the engine's playback
    // state and the drawn progress-arc angle, so the instrumented test compares
    // them against the engine StateFlow (the UI only displays the StateFlow).
    val PlaybackStateKey = SemanticsPropertyKey<String>("tile.playbackState")
    val ProgressArcDegKey = SemanticsPropertyKey<Float>("tile.progressArcDeg")
    // PLAY1 §1: the transport-paused flag (the 3.2 machine has no PAUSE row),
    // so the instrumented tests read the same snapshot the tile button draws.
    val PausedKey = SemanticsPropertyKey<Boolean>("tile.paused")
}
