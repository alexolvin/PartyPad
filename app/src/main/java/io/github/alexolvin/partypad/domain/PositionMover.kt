package io.github.alexolvin.partypad.domain

/**
 * Pure reordering of the tile list (3.3.4, D4). Moving a tile from position `from`
 * to position `to` is a **remove + insert**: the tile is removed at `from`, then
 * inserted at `to` in the shortened list; every tile between the two positions
 * shifts by one toward the freed slot. Positions are then re-assigned 0..N-1 in
 * the resulting order, so the set of [Tile.id] is invariant and positions stay
 * gapless (T-P1-1).
 *
 * Indices are 0-based, matching [Tile.position]. Example (1-based, 3.3): moving
 * position 1 to 5 moves index 0 to 4, turning `1 2 3 4 5 …` into `2 3 4 5 1 …`.
 *
 * Pure Kotlin — no android.* (gate G11).
 */
object PositionMover {

    /**
     * Return a new ordered list with the tile at [from] moved to [to] (0-based).
     * The input order defines the positions; the result is re-numbered 0..N-1.
     */
    fun move(tiles: List<Tile>, from: Int, to: Int): List<Tile> {
        require(from in tiles.indices) { "from out of range: $from for ${tiles.size} tiles" }
        require(to in tiles.indices) { "to out of range: $to for ${tiles.size} tiles" }
        val item = tiles[from]
        val reordered = tiles.toMutableList().apply { removeAt(from) }
        reordered.add(to, item)
        return reordered.mapIndexed { index, tile -> tile.copy(position = index) }
    }
}
