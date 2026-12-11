package io.github.alexolvin.partypad

import io.github.alexolvin.partypad.config.Tunables
import io.github.alexolvin.partypad.domain.PositionMover
import io.github.alexolvin.partypad.domain.Tile
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * T-P1-1: PositionMover — all (from, to) pairs for N=28. After every move the
 * set of ids is invariant, positions are gapless 0..27, and the order matches
 * remove+insert. Includes the 3.3 example (1→5).
 */
class PositionMoverTest {

    private fun baseTiles(n: Int = Tunables.totalTiles): List<Tile> =
        (0 until n).map { Tile(id = "id-$it", position = it, name = "T$it") }

    /** Reference remove+insert on the id list (independent of PositionMover). */
    private fun expectedRemoveInsert(ids: List<String>, from: Int, to: Int): List<String> {
        val item = ids[from]
        val without = ids.toMutableList().also { it.removeAt(from) }
        without.add(to, item)
        return without
    }

    @Test
    fun allPairs_preserveIds_gaplessPositions_removeInsertOrder() {
        val n = Tunables.totalTiles
        val base = baseTiles(n)
        val baseIds = base.map { it.id }
        for (from in 0 until n) {
            for (to in 0 until n) {
                val moved = PositionMover.move(base, from, to)
                assertEquals("ids must be invariant (from=$from,to=$to)", baseIds.toSet(), moved.map { it.id }.toSet())
                assertEquals("positions must be gapless 0..${n - 1}", (0 until n).toList(), moved.map { it.position }.sorted())
                assertEquals(
                    "order must be remove+insert (from=$from,to=$to)",
                    expectedRemoveInsert(baseIds, from, to),
                    moved.map { it.id },
                )
            }
        }
    }

    @Test
    fun samePosition_isNoOp() {
        val base = baseTiles()
        for (i in base.indices) {
            assertEquals(base, PositionMover.move(base, i, i))
        }
    }

    @Test
    fun specExample_position1_to_position5() {
        // 3.3: "1→5 даёт старые 2,3,4,5 → 1,2,3,4" (1-based) == index 0 -> 4.
        val base = baseTiles(5)
        val moved = PositionMover.move(base, 0, 4)
        assertEquals(listOf("id-1", "id-2", "id-3", "id-4", "id-0"), moved.map { it.id })
        assertEquals(listOf(0, 1, 2, 3, 4), moved.map { it.position })
    }

    @Test
    fun reverseMove_index4_to_index0() {
        val base = baseTiles(5)
        val moved = PositionMover.move(base, 4, 0)
        assertEquals(listOf("id-4", "id-0", "id-1", "id-2", "id-3"), moved.map { it.id })
    }
}
