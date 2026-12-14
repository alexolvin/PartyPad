package io.github.alexolvin.partypad

import io.github.alexolvin.partypad.config.Tunables
import io.github.alexolvin.partypad.domain.GridPaging
import io.github.alexolvin.partypad.domain.GridSpec
import io.github.alexolvin.partypad.domain.Tile
import io.github.alexolvin.partypad.domain.defaultTiles
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * PGN1: page windowing over the position-ordered store — the JVM checks:
 *  - clampPages keeps a stored value inside the stepper range;
 *  - capacity is pages × L × S (the whole paged window);
 *  - pagePositions slices the store into consecutive windows, clamping
 *    out-of-range pages;
 *  - pageTiles returns the matching page's tiles in store order;
 *  - firstBlockedPage reports the 1-based first page beyond a reduction that
 *    still carries data (the stepper block), null when every later tile is
 *    empty;
 *  - padToStore fills an old 28-row document up to the full store.
 */
class GridPagingTest {

    private val spec = GridSpec(7, 4)

    /** The full store with [dataAt] positions carrying a name. */
    private fun store(vararg dataAt: Int): List<Tile> =
        defaultTiles().map { tile ->
            if (tile.position in dataAt) tile.copy(name = "n${tile.position}") else tile
        }

    @Test
    fun clampPagesKeepsRange() {
        assertEquals(Tunables.gridPagesMin, GridPaging.clampPages(-5))
        assertEquals(Tunables.gridPagesDefault, GridPaging.clampPages(Tunables.gridPagesDefault))
        assertEquals(Tunables.gridPagesMax, GridPaging.clampPages(99))
    }

    @Test
    fun capacityIsPagesTimesGrid() {
        assertEquals(28, GridPaging.capacity(spec, 1))
        assertEquals(140, GridPaging.capacity(spec, Tunables.gridPagesMax))
    }

    @Test
    fun pagePositionsSliceTheStore() {
        assertEquals(0..27, GridPaging.pagePositions(spec, 3, 0))
        assertEquals(28..55, GridPaging.pagePositions(spec, 3, 1))
        assertEquals(56..83, GridPaging.pagePositions(spec, 3, 2))
        // Out-of-range pages clamp to the first/last one.
        assertEquals(56..83, GridPaging.pagePositions(spec, 3, 9))
        assertEquals(0..27, GridPaging.pagePositions(spec, 3, -1))
    }

    @Test
    fun pageTilesReturnThePageInStoreOrder() {
        val tiles = store(0, 28, 56)
        val page1 = GridPaging.pageTiles(tiles, spec, 3, 1)
        assertEquals(28, page1.size)
        assertEquals((28 until 56).toList(), page1.map { it.position })
        assertEquals("n28", page1.first { it.position == 28 }.name)
    }

    @Test
    fun firstBlockedPageReportsDataBeyondTheWindow() {
        // No data at all — any reduction is free.
        assertNull(GridPaging.firstBlockedPage(store(), spec, 2))
        // Data on page 2 (position 28) blocks a 3 → 1 reduction...
        val tiles = store(28)
        assertEquals(2, GridPaging.firstBlockedPage(tiles, spec, 1))
        // ...but a 2-page window already covers it.
        assertNull(GridPaging.firstBlockedPage(tiles, spec, 2))
        // Data on the last page blocks any reduction below the full range.
        assertEquals(
            Tunables.gridPagesMax,
            GridPaging.firstBlockedPage(store(139), spec, Tunables.gridPagesMax - 1),
        )
    }

    @Test
    fun padToStoreFillsAnOldDocument() {
        val old = defaultTiles().take(28)
        val padded = GridPaging.padToStore(old)
        assertEquals(Tunables.totalTiles, padded.size)
        assertEquals((0 until Tunables.totalTiles).toList(), padded.map { it.position })
        assertEquals(old, padded.take(28))
        // The padding rows are empty defaults.
        for (pos in 28 until Tunables.totalTiles) {
            assertEquals("", padded[pos].name)
        }
    }
}