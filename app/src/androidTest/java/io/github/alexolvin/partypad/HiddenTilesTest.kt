package io.github.alexolvin.partypad

import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * T-P1-2 (instrumented Room half): fill the store with the full paged tile
 * set ([Tunables.totalTiles] rows, PGN1), change the grid size 7×4 → 3×1 → 7×4,
 * and assert every stored record is byte-equal to the original at every step.
 * The grid change only moves the visible window — it never rewrites a row (3.1).
 */
class HiddenTilesTest {

    @Test
    fun gridChange_doesNotMutateStoredTiles() = runBlocking {
        val c = ApplicationProvider.getApplicationContext<TestApp>().container
        c.database.tiles().deleteAll()

        val known = TestFixtures.knownStore()
        c.tileRepository.upsertAll(known)

        // 7×4 — the full paged store, all rows intact
        c.settings.setGridLong(7)
        c.settings.setGridShort(4)
        assertEquals(known, c.tileRepository.loadAll())

        // 3×1 — the window shrinks to 3, but every row is untouched
        c.settings.setGridLong(3)
        c.settings.setGridShort(1)
        assertEquals(known, c.tileRepository.loadAll())

        // back to 7×4
        c.settings.setGridLong(7)
        c.settings.setGridShort(4)
        assertEquals(known, c.tileRepository.loadAll())
    }
}
