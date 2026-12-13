package io.github.alexolvin.partypad.ui.tile

/**
 * UX8 §1: tile-layer measurement hook — diagnostic only. The debug and preview
 * init providers install a logcat logger ([TileLayoutProbeLog] in the diag
 * source dir); release keeps null (gate G6), where the call sites inside
 * TileView/TileContent are a single null check per layout pass and change no
 * behaviour. The hook reports the LAYOUT size and window position of one named
 * layer; the rotation report derives the rotated/zoomed footprints from those
 * numbers (graphicsLayer transforms are draw-time only and never alter the
 * reported layout values).
 */
object TileLayoutProbe {

    /** position, layer name, layout width/height px, top-left corner in window px. */
    @Volatile
    var onLayer: ((position: Int, layer: String, wPx: Int, hPx: Int, winLeftPx: Int, winTopPx: Int) -> Unit)? =
        null
}