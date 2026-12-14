package io.github.alexolvin.partypad

import io.github.alexolvin.partypad.config.Tunables
import io.github.alexolvin.partypad.domain.Tile

/**
 * Deterministic full-store fixture shared by the P1 instrumented tests
 * (T-P1-2, T-P1-7) — one row per [Tunables.totalTiles] position (PGN1).
 * ids and positions are fixed so a write in one instrument run can be
 * compared against a read in a later run (across a `pb force_stop`).
 */
object TestFixtures {
    fun knownStore(): List<Tile> =
        (0 until Tunables.totalTiles).map {
            Tile(id = "id-$it", position = it, name = "T$it")
        }
}
