package io.github.alexolvin.partypad.domain

import io.github.alexolvin.partypad.config.Tunables

/**
 * REL1 §1: shrink the visible grid (a smaller L x S) without losing data.
 *
 * A tile carries data when it has at least one of: name, photo, track, a
 * colour other than grey, or track parameters different from the defaults
 * ([Tile.hasData]). Tiles carrying data at positions >= the new capacity move
 * to free positions < the new capacity — ascending tile number, first free
 * position for the first movable tile; tiles carrying data at positions < the
 * capacity stay where they are. When the free positions do not fit every
 * movable tile, the overflow (the largest tile numbers) is reported through
 * [Plan.deleted] so the UI can ask before deleting them; the plan then empties
 * those tiles in place — the store always keeps [Tunables.totalTiles] rows.
 * With PGN1 the caller passes the whole paged window as the capacity
 * ([GridPaging.capacity] = pages × L × S), so a row/column shrink keeps every
 * page's data.
 *
 * Growing the grid never needs a plan: with capacity >= the stored tiles, no
 * tile is movable and the plan is the identity.
 *
 * Pure Kotlin — no android.* (gate G11), no numeric literals beyond 0/1/-1
 * (gate G1).
 */
object GridShrinker {

    /** The outcome of planning a shrink to [capacity] visible tiles. */
    data class Plan(
        /** The full ordered tile list to write back (one row per store position). */
        val tiles: List<Tile>,
        /** Data tiles that do not fit the new capacity, ascending tile number
         *  (the overflow is the largest numbers among the movable ones);
         *  empty when every data tile fits (no dialog needed). */
        val deleted: List<Tile>,
    ) {
        /** True when the shrink would delete data tiles — the UI must confirm. */
        val hasDeletions: Boolean get() = deleted.isNotEmpty()
    }

    /**
     * Plan the move of data tiles into the first [capacity] positions.
     * [tiles] is the store's ordered list (one row per position); the result
     * is a full store-length list ready for a single-transaction write.
     */
    fun plan(tiles: List<Tile>, capacity: Int): Plan {
        val byPos = tiles.associateBy { it.position }
        // Movable: data tiles outside the new window, ascending tile number.
        val moving = tiles.filter { it.position >= capacity && it.hasData }
            .sortedBy { it.position }
        // Free slots inside the new window: positions whose current tile
        // carries no data.
        val free = (0 until capacity).filter { pos -> byPos[pos]?.hasData != true }
        // First free position for the first movable tile, and so on; the zip
        // stops at the shorter list, so an overflow never overwrites a data
        // tile inside the window.
        val placed = moving.zip(free)
        // The overflow is the tail of the movable list — the largest numbers.
        val deleted = moving.drop(free.size)

        val next = byPos.toMutableMap()
        placed.forEach { (tile, target) ->
            // The target holds an empty tile. Swap the two rows instead of
            // emptying the source in place: the data tile keeps its id at the
            // target and the displaced empty tile takes the freed position, so
            // every store id stays unique — a duplicated id would make
            // the REPLACE upsert overwrite one of the two rows and lose data.
            val displaced = next.getValue(target)
            next[target] = tile.copy(position = target)
            next[tile.position] = displaced.copy(position = tile.position)
        }
        deleted.forEach { tile -> next[tile.position] = tile.emptied() }
        val result = next.keys.sorted().map { pos -> next.getValue(pos).copy(position = pos) }
        return Plan(result, deleted)
    }

    /** A data tile with every field reset to the empty defaults (id kept). */
    private fun Tile.emptied(): Tile = copy(
        name = "",
        color = TileColor.GREY,
        photoPath = null,
        audioUri = null,
        audioDisplayName = null,
        audioDurationMs = null,
        startMs = null,
        endMs = null,
        photoTransform = PhotoTransform.Identity,
        fadeInMs = Tunables.fadeInDefaultMs,
        fadeOutMs = Tunables.fadeOutDefaultMs,
        gainDbX10 = Tunables.gainDefaultDbX10,
    )
}