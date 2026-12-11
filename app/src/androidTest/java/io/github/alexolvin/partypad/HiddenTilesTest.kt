package io.github.alexolvin.partypad

import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * T-P1-2 (instrumented Room half): fill the store with 28 tiles, change the grid
 * size 7×4 → 3×1 → 7×4, and assert all 28 stored records are byte-equal to the
 * originals at every step. The grid change only moves the visible window — it
 * never rewrites a row (3.1).
 */
class HiddenTilesTest {

    @Test
    fun gridChange_doesNotMutateStoredTiles() = runBlocking {
        val c = ApplicationProvider.getApplicationContext<TestApp>().container
        c.database.tiles().deleteAll()

        val known = TestFixtures.knownTiles28()
        c.tileRepository.upsertAll(known)

        // 7×4 — full 28-tile store, all rows intact
        c.settings.setGridLong(7)
        c.settings.setGridShort(4)
        assertEquals(known, c.tileRepository.loadAll())

        // 3×1 — the window shrinks to 3, but all 28 rows are untouched
        c.settings.setGridLong(3)
        c.settings.setGridShort(1)
        assertEquals(known, c.tileRepository.loadAll())

        // back to 7×4
        c.settings.setGridLong(7)
        c.settings.setGridShort(4)
        assertEquals(known, c.tileRepository.loadAll())
    }
}
