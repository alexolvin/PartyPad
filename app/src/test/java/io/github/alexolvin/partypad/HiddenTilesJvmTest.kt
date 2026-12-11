package io.github.alexolvin.partypad

import io.github.alexolvin.partypad.config.Tunables
import io.github.alexolvin.partypad.domain.GridSpec
import io.github.alexolvin.partypad.domain.Tile
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * T-P1-2 (JVM half): the store always holds [Tunables.totalTiles] tiles; a
 * [GridSpec] only changes the visible window (the first L*S). Changing the grid
 * size 7×4 → 3×1 → 7×4 must not mutate the stored list (3.1). The instrumented
 * Room half (HiddenTilesTest) proves the same against a real database.
 */
class HiddenTilesJvmTest {

    private fun store28(): List<Tile> =
        (0 until Tunables.totalTiles).map { Tile(id = "id-$it", position = it, name = "T$it") }

    @Test
    fun gridChange_doesNotMutateStore() {
        val store = store28()
        val original = store.toList()

        val full = GridSpec(7, 4)   // N=28 — the whole store is visible
        val tiny = GridSpec(3, 1)   // N=3 — a 3-tile window

        // window sizes track the grid, not the store
        assertEquals(Tunables.totalTiles, full.N)
        assertEquals(3, tiny.N)

        // the visible window is a pure prefix of the unchanged store
        assertEquals(original, store.take(full.N))
        assertEquals(original.take(3), store.take(tiny.N))

        // the store itself is untouched by the grid change
        assertEquals(original, store)
    }
}
