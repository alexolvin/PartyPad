package io.github.alexolvin.partypad.ui.main

import kotlin.jvm.Volatile

/**
 * UX2 §3.2.1 mirror channel: the grid publishes the cell size it actually
 * measured so the editor preview can share the tile's true aspect ratio. The
 * editor cannot recompute the grid cell height cheaply — it depends on the top
 * bar height, which depends on the device status-bar insets — and a wrong
 * aspect ratio crops the photo differently than the grid tile (UX2-E3 SSIM).
 * Process-local only, never persisted; when absent (editor restored cold) the
 * editor falls back to its formula geometry.
 */
internal object GridGeometryCache {

    @Volatile
    private var specL = 0
    @Volatile
    private var specS = 0
    @Volatile
    private var cellWidthPx = 0f
    @Volatile
    private var cellHeightPx = 0f

    fun record(l: Int, s: Int, widthPx: Float, heightPx: Float) {
        specL = l
        specS = s
        cellWidthPx = widthPx
        cellHeightPx = heightPx
    }

    /** Last measured cell size (px) for the L x S spec, or null if unknown. */
    fun cellFor(l: Int, s: Int): Pair<Float, Float>? =
        if (specL == l && specS == s && cellWidthPx > 0f && cellHeightPx > 0f) {
            Pair(cellWidthPx, cellHeightPx)
        } else {
            null
        }
}