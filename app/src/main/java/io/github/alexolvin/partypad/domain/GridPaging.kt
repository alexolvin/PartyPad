package io.github.alexolvin.partypad.domain

import io.github.alexolvin.partypad.config.Tunables

/**
 * PGN1: page windowing over the position-ordered store. A [GridSpec] page
 * shows [GridSpec.N] consecutive tiles; [Tunables.gridPagesMin]..[Tunables.gridPagesMax]
 * such pages form the swipeable pager of the main screen. The store always
 * holds [Tunables.totalTiles] rows, so growing the page count never needs a
 * write — only reducing it can be blocked by data tiles on the later pages
 * ([firstBlockedPage]).
 *
 * Pure Kotlin — no android.* (gate G11), no numeric literals beyond 0/1/-1
 * (gate G1).
 */
object GridPaging {

    /** The number of pages actually shown — the stored value clamped to range. */
    fun clampPages(pages: Int): Int =
        pages.coerceIn(Tunables.gridPagesMin, Tunables.gridPagesMax)

    /** The store capacity the configuration shows: every page of [spec]. */
    fun capacity(spec: GridSpec, pages: Int): Int = spec.N * clampPages(pages)

    /** The 0-based store positions of the 0-based [page] of a [pages]-page grid. */
    fun pagePositions(spec: GridSpec, pages: Int, page: Int): IntRange {
        val count = clampPages(pages)
        val p = page.coerceIn(0, count - 1)
        return (p * spec.N) until ((p + 1) * spec.N)
    }

    /** The tiles of the 0-based [page] in store order (the store is ordered by
     *  position, so a page is the matching prefix window). */
    fun pageTiles(tiles: List<Tile>, spec: GridSpec, pages: Int, page: Int): List<Tile> {
        val range = pagePositions(spec, pages, page)
        return tiles.filter { it.position in range }
    }

    /**
     * The 1-based number of the first page at or beyond [pages] that still
     * carries a data tile ([Tile.hasData]), or `null` when every tile beyond
     * the window is empty. The page-count stepper blocks a reduction while
     * this is non-null (owner decision: «не уменьшить с предупреждением» —
     * the data tiles must be cleared or moved first; no silent deletion).
     */
    fun firstBlockedPage(tiles: List<Tile>, spec: GridSpec, pages: Int): Int? {
        val from = capacity(spec, pages)
        return tiles.firstOrNull { it.position >= from && it.hasData }
            ?.let { it.position / spec.N + 1 }
    }

    /**
     * Pads an imported tile list to the full store: positions the archive does
     * not carry become empty default tiles, the result is ordered by position
     * (the store invariant). v1–v3 `.ppad` documents carry 28 rows; the paged
     * store needs [Tunables.totalTiles].
     */
    fun padToStore(tiles: List<Tile>): List<Tile> {
        val byPos = tiles.associateBy { it.position }
        return (0 until Tunables.totalTiles).map { pos -> byPos[pos] ?: Tile(position = pos) }
    }
}