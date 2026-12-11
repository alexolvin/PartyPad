package io.github.alexolvin.partypad

import io.github.alexolvin.partypad.config.Tunables
import io.github.alexolvin.partypad.domain.Cell
import io.github.alexolvin.partypad.domain.GridSpec
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * T-P1-6: grid mapping. For every L∈3..7, S∈1..4, angle∈{0,90,180,270}:
 * position 1 is the viewer's top-left corner, and position→cell is a bijection.
 */
class GridSpecTest {

    @Test
    fun position1_isTopLeft_bijection_allCombos() {
        for (l in Tunables.gridLongMin..Tunables.gridLongMax) {
            for (s in Tunables.gridShortMin..Tunables.gridShortMax) {
                val spec = GridSpec(l, s)
                for (angle in Tunables.legalContentAngles) {
                    // position 1 -> viewer top-left
                    assertEquals(
                        "position 1 must be top-left (L=$l,S=$s,angle=$angle)",
                        Cell(0, 0),
                        spec.screenCell(1, angle),
                    )
                    // bijection over the portrait screen grid (L rows x S cols)
                    val cells = spec.positions.map { spec.screenCell(it, angle) }
                    assertEquals("N cells (L=$l,S=$s)", spec.N, cells.size)
                    assertEquals("distinct cells (L=$l,S=$s)", spec.N, cells.toSet().size)
                    for (c in cells) {
                        check(c.row in 0 until l && c.col in 0 until s) {
                            "cell out of screen grid: $c for L=$l S=$s"
                        }
                    }
                }
            }
        }
    }

    @Test
    fun referenceFrame_position1_topLeft_inverseMapping() {
        for (l in Tunables.gridLongMin..Tunables.gridLongMax) {
            for (s in Tunables.gridShortMin..Tunables.gridShortMax) {
                val spec = GridSpec(l, s)
                assertEquals(Cell(0, 0), spec.refCell(1))
                // refCell <-> positionAtRef are inverses
                for (p in spec.positions) {
                    val c = spec.refCell(p)
                    assertEquals(p, spec.positionAtRef(c.row, c.col))
                }
                // N = L*S
                assertEquals(l * s, spec.N)
            }
        }
    }

    @Test
    fun specRange_example5x2() {
        // 3.1 default L=5, S=2 -> N=10; position 1 top-left, row-major ref numbering.
        val spec = GridSpec(Tunables.gridLongDefault, Tunables.gridShortDefault)
        assertEquals(10, spec.N)
        // row-major ref: position 6 = row 1, col 0 (second row, first column)
        assertEquals(Cell(1, 0), spec.refCell(6))
    }

    @Test
    fun tileIndexAt_isInverseOfScreenCell() {
        // P2 grid layout uses tileIndexAt(row, col) to find the tile at a screen cell;
        // it must be the exact inverse of screenCell (position -> cell) for every combo.
        for (l in Tunables.gridLongMin..Tunables.gridLongMax) {
            for (s in Tunables.gridShortMin..Tunables.gridShortMax) {
                val spec = GridSpec(l, s)
                for (angle in Tunables.legalContentAngles) {
                    for (p in spec.positions) {
                        val c = spec.screenCell(p, angle)
                        // the 1-based position p has store index p-1 at cell (c.row, c.col)
                        assertEquals("p=$p L=$l S=$s", p - 1, spec.tileIndexAt(c.row, c.col))
                    }
                }
            }
        }
    }
}
