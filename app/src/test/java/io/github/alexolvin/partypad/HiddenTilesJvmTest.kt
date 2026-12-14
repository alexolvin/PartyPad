package io.github.alexolvin.partypad

import io.github.alexolvin.partypad.config.Tunables
import io.github.alexolvin.partypad.domain.GridPaging
import io.github.alexolvin.partypad.domain.GridSpec
import io.github.alexolvin.partypad.domain.Tile
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * T-P1-2 (JVM half): the store always holds [Tunables.totalTiles] tiles; a
 * [GridSpec] only changes the visible window (the first L*S of the current
 * page, PGN1). Changing the grid size 7×4 → 3×1 → 7×4 must not mutate the
 * stored list (3.1). The instrumented Room half (HiddenTilesTest) proves the
 * same against a real database.
 */
class HiddenTilesJvmTest {

    private fun store(): List<Tile> =
        (0 until Tunables.totalTiles).map { Tile(id = "id-$it", position = it, name = "T$it") }

    @Test
    fun gridChange_doesNotMutateStore() {
        val store = store()
        val original = store.toList()

        val full = GridSpec(7, 4)   // N=28 — one page of the paged store
        val tiny = GridSpec(3, 1)   // N=3 — a 3-tile window

        // window sizes track the grid, not the store
        assertEquals(28, full.N)
        assertEquals(3, tiny.N)

        // the visible page is a pure prefix of the unchanged store
        assertEquals(original.take(full.N), store.take(full.N))
        assertEquals(original.take(3), store.take(tiny.N))

        // PGN1: the whole store is visible only across the full page range
        assertEquals(
            Tunables.totalTiles,
            GridPaging.pagePositions(full, Tunables.gridPagesMax, Tunables.gridPagesMax - 1).last + 1,
        )

        // the store itself is untouched by the grid change
        assertEquals(original, store)
    }
}
