package io.github.alexolvin.partypad.debug

import android.util.Log
import io.github.alexolvin.partypad.ui.tile.TileLayoutProbe

/**
 * UX8 §1: installs the tile-layer measurement logger into [TileLayoutProbe].
 * Debug and preview init providers call [install] at startup; release never
 * merges the diag source dir (gate G6), so the probe hook stays null there.
 * One `UX8LAY` logcat line per measured layer: position, layer name, layout
 * size and window top-left — the rotation report derives the rotated/zoomed
 * footprints from these numbers.
 */
object TileLayoutProbeLog {

    const val TAG = "UX8LAY"

    fun install() {
        TileLayoutProbe.onLayer = { position, layer, wPx, hPx, winLeftPx, winTopPx ->
            Log.i(TAG, "pos=$position layer=$layer size=${wPx}x$hPx win=($winLeftPx,$winTopPx)")
        }
    }
}