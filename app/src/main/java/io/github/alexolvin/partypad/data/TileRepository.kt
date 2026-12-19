package io.github.alexolvin.partypad.data

import androidx.room.withTransaction
import io.github.alexolvin.partypad.config.Tunables
import io.github.alexolvin.partypad.domain.GridSpec
import io.github.alexolvin.partypad.domain.PhotoTransform
import io.github.alexolvin.partypad.domain.Tile
import io.github.alexolvin.partypad.domain.TileColor
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * Repository over the `tiles` table (3.7). The store always holds
 * [io.github.alexolvin.partypad.config.Tunables.totalTiles] tiles ordered by
 * position; a [GridSpec] page shows `L*S` of them (3.1, PGN1 — the pages are
 * consecutive windows of the same ordered store). Changing the grid size or
 * the page count only changes that window — the stored rows are untouched
 * (T-P1-2).
 */
class TileRepository(private val db: AppDatabase) {

    private val dao: TilesDao
        get() = db.tiles()

    /** The whole store, ordered by position. */
    suspend fun loadAll(): List<Tile> = dao.getAllOrdered().map { it.toDomain() }

    /** Reactive version of [loadAll]: re-emits on any tiles-table change. */
    fun observeAll(): Flow<List<Tile>> = dao.observeAll().map { list -> list.map { it.toDomain() } }

    suspend fun count(): Int = dao.count()

    suspend fun save(tile: Tile) {
        dao.upsert(tile.toEntity())
    }

    suspend fun upsertAll(tiles: List<Tile>) {
        tiles.forEach { dao.upsert(it.toEntity()) }
    }

    /**
     * PGN1: tops the store up to [Tunables.totalTiles] rows. A fresh install
     * seeds the whole set; an install upgraded from the 28-row store only gets
     * the missing positions — existing rows (and their data) are never touched.
     * Runs on every app start (one count + at most a few inserts).
     */
    suspend fun ensureStoreSize() {
        val existing = dao.getAllOrdered().map { it.position }.toSet()
        val missing = (0 until Tunables.totalTiles).filter { it !in existing }
        if (missing.isEmpty()) return
        db.withTransaction {
            missing.forEach { pos -> dao.upsert(Tile(position = pos).toEntity()) }
        }
    }

    /**
     * DEL1: delete one tile — the row is removed, the remaining rows compact
     * their positions to 0..n-1 in one transaction, and [ensureStoreSize]
     * tops the store back up to [Tunables.totalTiles] empty rows (the 3.7
     * invariant). The tile's photo file is deleted by the editor
     * (PhotoImporter.deletePhoto).
     */
    suspend fun deleteTile(id: String) {
        db.withTransaction {
            dao.deleteById(id)
            val remaining = dao.getAllOrdered().map { it.toDomain() }
            remaining.forEachIndexed { index, tile ->
                if (tile.position != index) {
                    dao.upsert(tile.copy(position = index).toEntity())
                }
            }
        }
        ensureStoreSize()
    }

    // --- DS3 §1.1: partial updates ------------------------------------------
    // Each method writes only its own columns of the row, so an editor save of
    // one field group can never overwrite the other fields (name, photo,
    // colour, track) with values from a stale or default draft.

    suspend fun updateName(id: String, name: String) =
        dao.updateName(id, name, System.currentTimeMillis())

    suspend fun updateColor(id: String, color: TileColor) =
        dao.updateColor(id, color.key, System.currentTimeMillis())

    suspend fun updatePhoto(id: String, photoPath: String?, transform: PhotoTransform) =
        dao.updatePhoto(
            id,
            photoPath,
            transform.scale,
            transform.offsetX,
            transform.offsetY,
            System.currentTimeMillis(),
        )

    suspend fun updateBounds(id: String, startMs: Long?, endMs: Long?) =
        dao.updateBounds(id, startMs, endMs, System.currentTimeMillis())

    suspend fun updateAudio(
        id: String,
        uri: String?,
        displayName: String?,
        durationMs: Long?,
        startMs: Long?,
        endMs: Long?,
    ) = dao.updateAudio(
        id,
        uri,
        displayName,
        durationMs,
        startMs,
        endMs,
        System.currentTimeMillis(),
    )

    suspend fun updateParams(id: String, fadeInMs: Int, fadeOutMs: Int, gainDbX10: Int) =
        dao.updateParams(id, fadeInMs, fadeOutMs, gainDbX10, System.currentTimeMillis())

    /** UX12 §2: the equalizer group — the eq columns, nothing else (DS3 §1.1). */
    suspend fun updateEq(id: String, eqDbX10: List<Int>) =
        dao.updateEq(
            id,
            eqDbX10.getOrElse(0) { Tunables.eqDefaultDbX10 },
            eqDbX10.getOrElse(1) { Tunables.eqDefaultDbX10 },
            eqDbX10.getOrElse(2) { Tunables.eqDefaultDbX10 },
            eqDbX10.getOrElse(3) { Tunables.eqDefaultDbX10 },
            eqDbX10.getOrElse(4) { Tunables.eqDefaultDbX10 },
            eqDbX10.getOrElse(5) { Tunables.eqDefaultDbX10 },
            eqDbX10.getOrElse(6) { Tunables.eqDefaultDbX10 },
            System.currentTimeMillis(),
        )

    /**
     * Atomically replace every tile row in a single transaction (3.3.4 position
     * move: the whole reordered list is written at once, T-P1-1 / T-P3-9).
     */
    suspend fun replaceAll(tiles: List<Tile>) {
        db.withTransaction {
            tiles.forEach { dao.upsert(it.toEntity()) }
        }
    }

    /**
     * Replace the WHOLE tile set (UX3 §2.3 import): every existing row is
     * deleted and [tiles] written in a single transaction, so a rejected or
     * failed import leaves the previous rows untouched.
     */
    suspend fun replaceWith(tiles: List<Tile>) {
        db.withTransaction {
            dao.deleteAll()
            tiles.forEach { dao.upsert(it.toEntity()) }
        }
    }
}
