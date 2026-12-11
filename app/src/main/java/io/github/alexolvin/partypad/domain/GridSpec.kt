package io.github.alexolvin.partypad.domain

import io.github.alexolvin.partypad.config.Tunables

/** A grid cell: [row] from the top, [col] from the left (0-based). */
data class Cell(val row: Int, val col: Int)

/**
 * The tile grid (3.1). [L] is the long side (the reference frame's column count),
 * [S] the short side (the reference frame's row count).
 *
 * **Reference frame ("эталонная рамка")** — landscape: [S] rows × [L] columns,
 * numbered row-major, left→right, top→bottom, starting at 1. So position 1 is the
 * reference frame's top-left corner. This is the canonical numbering shown as tile
 * badges and stored in [Tile.position].
 *
 * **On-screen grid** — portrait: [L] rows × [S] columns. The reference frame maps
 * onto it by a transpose (each reference-frame column becomes a screen row). The
 * grid layout is fixed on screen (T-P2-1) and does not depend on the physical
 * device [angle] — only each tile's *content* rotates (P2). Consequently
 * [screenCell] is a bijection with position 1 at the viewer's top-left corner for
 * every legal [angle] (T-P1-6).
 *
 * Pure Kotlin — no android.* (gate G11); ranges/angles from [Tunables] (gate G1).
 */
class GridSpec(val L: Int, val S: Int) {

    init {
        require(L in Tunables.gridLongMin..Tunables.gridLongMax) { "L out of range: $L" }
        require(S in Tunables.gridShortMin..Tunables.gridShortMax) { "S out of range: $S" }
    }

    /** Number of visible tiles ([Tile.position] 0..N-1; positions 1..N 1-based). */
    val N: Int
        get() = L * S

    /** The visible 1-based positions. */
    val positions: IntRange
        get() = 1..N

    /** The reference-frame cell ([S] rows × [L] cols) of a 1-based [position]. */
    fun refCell(position: Int): Cell {
        check(position in positions) { "position out of range: $position" }
        val i = position - 1
        return Cell(row = i / L, col = i % L)
    }

    /** The 1-based position of a reference-frame (row, col). Inverse of [refCell]. */
    fun positionAtRef(row: Int, col: Int): Int {
        check(row in 0 until S) { "row out of range: $row" }
        check(col in 0 until L) { "col out of range: $col" }
        return row * L + col + 1
    }

    /**
     * The on-screen portrait cell ([L] rows × [S] cols) of a 1-based [position].
     * Position 1 is the viewer's top-left corner. The result is independent of
     * [angle] (the grid is fixed on screen; see the class doc) — [angle] is
     * validated and accepted so callers make the rotation explicit.
     */
    fun screenCell(position: Int, angle: Int): Cell {
        check(isLegalAngle(angle)) { "illegal content angle: $angle" }
        val c = refCell(position)
        return Cell(row = c.col, col = c.row)
    }

    /** True for the four legal content-rotation angles (3.1, D3). */
    fun isLegalAngle(angle: Int): Boolean = angle in Tunables.legalContentAngles

    /**
     * The 0-based store index ([Tile.position]) of the tile occupying the on-screen
     * cell ([row], [col]) of the portrait grid ([L] rows × [S] cols). The inverse of
     * [screenCell]: a tile with 1-based position `p = col * L + row + 1` sits at
     * (row, col), so its store index is `col * L + row`.
     */
    fun tileIndexAt(row: Int, col: Int): Int {
        check(row in 0 until L) { "row out of range: $row" }
        check(col in 0 until S) { "col out of range: $col" }
        return col * L + row
    }
}
