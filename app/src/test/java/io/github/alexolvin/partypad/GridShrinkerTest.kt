package io.github.alexolvin.partypad

import io.github.alexolvin.partypad.config.Tunables
import io.github.alexolvin.partypad.domain.GridShrinker
import io.github.alexolvin.partypad.domain.Tile
import io.github.alexolvin.partypad.domain.TileColor
import io.github.alexolvin.partypad.domain.defaultTiles
import io.github.alexolvin.partypad.domain.hasData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * REL1 §1: the grid-shrink plan — the JVM checks from the task spec.
 *  (a) 10→6 with data on 2, 7, 9 — silent move, no dialog;
 *  (b) 10→4 with data on all 10 — the overflow is the six largest numbers
 *      (the dialog shows them as №5–№10); applying the plan keeps 1–4;
 *  (d) growth 4→10 — the plan is the identity, data untouched.
 * The (b) «Отмена» read-back, the (b) «Удалить и уменьшить» apply and the
 * (c) «Сохранить копию» export flow are UI-level — Xiaomi instrumented tests.
 */
class GridShrinkerTest {

    /** The full paged store with [dataAt] positions carrying a name. */
    private fun storeWithData(vararg dataAt: Int): List<Tile> =
        defaultTiles().map { tile ->
            if (tile.position in dataAt) tile.copy(name = "n${tile.position}") else tile
        }

    private fun at(tiles: List<Tile>, position: Int): Tile =
        tiles.first { it.position == position }

    // (a) 10→6, data on 2, 7, 9 → 2 stays, 7 and 9 move to the free 0 and 1.
    @Test
    fun shrinkMovesDataTilesIntoFirstFreeSlots() {
        val before = storeWithData(2, 7, 9)
        val plan = GridShrinker.plan(before, capacity = 6)

        assertFalse("no overflow — the UI must not ask", plan.hasDeletions)
        val after = plan.tiles
        // Tile 2 stays in place, data intact.
        assertEquals(at(before, 2), at(after, 2))
        // 7 and 9 moved — ascending tile number, first free position each.
        assertEquals(at(before, 7).copy(position = 0), at(after, 0))
        assertEquals(at(before, 9).copy(position = 1), at(after, 1))
        // Their old positions became empty rows (each holds the empty tile
        // displaced from the target it swapped with), still grey and data-free.
        assertFalse(at(after, 7).hasData)
        assertEquals(TileColor.GREY, at(after, 7).color)
        assertFalse(at(after, 9).hasData)
        assertEquals(TileColor.GREY, at(after, 9).color)
        // The swap keeps every one of the 28 ids exactly once — the store's
        // primary key must stay unique across the 28 rows.
        assertEquals(before.map { it.id }.sorted(), after.map { it.id }.sorted())
        // The rest of the window is untouched.
        for (pos in 3..5) assertEquals(at(before, pos), at(after, pos))
    }

    // (b) 10→4, data on all 10 → the dialog carries K=6, numbers 5–10.
    @Test
    fun shrinkReportsOverflowWhenNoFreeSlots() {
        val before = storeWithData(0, 1, 2, 3, 4, 5, 6, 7, 8, 9)
        val plan = GridShrinker.plan(before, capacity = 4)

        assertTrue(plan.hasDeletions)
        assertEquals(6, plan.deleted.size)
        // The overflow is the largest numbers — positions 4..9, №5–№10.
        assertEquals(listOf(4, 5, 6, 7, 8, 9), plan.deleted.map { it.position })
        // Applying the plan: 1–4 stay with their data, everything else empty.
        val after = plan.tiles
        for (pos in 0..3) assertEquals(at(before, pos), at(after, pos))
        for (pos in 4 until Tunables.totalTiles) assertFalse(at(after, pos).hasData)
    }

    // (d) growth 4→10 — nothing is movable, the plan is the identity.
    @Test
    fun growthPlanIsIdentity() {
        val before = storeWithData(0, 1, 2, 3)
        val plan = GridShrinker.plan(before, capacity = 10)

        assertFalse(plan.hasDeletions)
        assertEquals(before, plan.tiles)
    }

    // Partial free space: the first free slots take the smallest movable
    // tiles; only the largest number overflows, a data tile inside the
    // window is never overwritten.
    @Test
    fun overflowDropsOnlyTheLargestNumbers() {
        val before = storeWithData(0, 1, 2, 3, 7, 8, 9)
        val plan = GridShrinker.plan(before, capacity = 6)

        assertTrue(plan.hasDeletions)
        assertEquals(listOf(9), plan.deleted.map { it.position })
        val after = plan.tiles
        assertEquals(at(before, 7).copy(position = 4), at(after, 4))
        assertEquals(at(before, 8).copy(position = 5), at(after, 5))
        assertFalse(at(after, 9).hasData)
        for (pos in 0..3) assertEquals(at(before, pos), at(after, pos))
    }

    // A tile whose only data is track parameters (fade / gain) counts as
    // data — §1 definition — and moves like any other.
    @Test
    fun trackParametersOnlyTileCountsAsData() {
        val before = defaultTiles().map { tile ->
            if (tile.position == 7) tile.copy(fadeOutMs = Tunables.fadeOutDefaultMs + 100) else tile
        }
        assertTrue(at(before, 7).hasData)
        val plan = GridShrinker.plan(before, capacity = 6)

        assertFalse(plan.hasDeletions)
        assertEquals(at(before, 7).copy(position = 0), at(plan.tiles, 0))
    }

    // The store invariant after any plan: 28 rows, unique positions 0..27,
    // every id kept exactly once.
    @Test
    fun planKeepsStoreInvariants() {
        val before = storeWithData(0, 1, 2, 3, 4, 5, 6, 7, 8, 9)
        val after = GridShrinker.plan(before, capacity = 4).tiles

        assertEquals(Tunables.totalTiles, after.size)
        assertEquals((0 until Tunables.totalTiles).toList(), after.map { it.position })
        assertEquals(before.map { it.id }.sorted(), after.map { it.id }.sorted())
    }
}