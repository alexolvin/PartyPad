package io.github.alexolvin.partypad.data

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.RoomDatabase
import kotlinx.coroutines.flow.Flow

/** Data access for the `tiles` table (3.7). Always [io.github.alexolvin.partypad.config.Tunables.totalTiles] rows (PGN1). */
@Dao
interface TilesDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: TileEntity)

    @Query("SELECT * FROM tiles ORDER BY position ASC")
    suspend fun getAllOrdered(): List<TileEntity>

    /** DEL1: delete a single tile row; the repository compacts positions. */
    @Query("DELETE FROM tiles WHERE id = :id")
    suspend fun deleteById(id: String)

    /** Reactive version of [getAllOrdered]: re-emits on any tiles-table change. */
    @Query("SELECT * FROM tiles ORDER BY position ASC")
    fun observeAll(): Flow<List<TileEntity>>

    @Query("SELECT * FROM tiles WHERE position = :position LIMIT 1")
    suspend fun getByPosition(position: Int): TileEntity?

    // DS3 §1.1: partial updates — each statement writes only its own columns,
    // so an editor save can never overwrite the fields it did not change (the
    // full-row REPLACE upsert used to be the only write, and a stale draft
    // wrote default name/photo/color/track over a healthy row).
    @Query("UPDATE tiles SET name = :name, updated_at = :updatedAt WHERE id = :id")
    suspend fun updateName(id: String, name: String, updatedAt: Long)

    @Query("UPDATE tiles SET color_key = :colorKey, updated_at = :updatedAt WHERE id = :id")
    suspend fun updateColor(id: String, colorKey: String, updatedAt: Long)

    @Query(
        "UPDATE tiles SET photo_path = :photoPath, photo_scale = :photoScale," +
            " photo_offset_x = :photoOffsetX, photo_offset_y = :photoOffsetY," +
            " updated_at = :updatedAt WHERE id = :id",
    )
    suspend fun updatePhoto(
        id: String,
        photoPath: String?,
        photoScale: Float,
        photoOffsetX: Float,
        photoOffsetY: Float,
        updatedAt: Long,
    )

    @Query(
        "UPDATE tiles SET start_ms = :startMs, end_ms = :endMs," +
            " updated_at = :updatedAt WHERE id = :id",
    )
    suspend fun updateBounds(id: String, startMs: Long?, endMs: Long?, updatedAt: Long)

    @Query(
        "UPDATE tiles SET audio_uri = :audioUri, audio_display_name = :audioDisplayName," +
            " audio_duration_ms = :audioDurationMs, start_ms = :startMs, end_ms = :endMs," +
            " updated_at = :updatedAt WHERE id = :id",
    )
    suspend fun updateAudio(
        id: String,
        audioUri: String?,
        audioDisplayName: String?,
        audioDurationMs: Long?,
        startMs: Long?,
        endMs: Long?,
        updatedAt: Long,
    )

    @Query(
        "UPDATE tiles SET fade_in_ms = :fadeInMs, fade_out_ms = :fadeOutMs," +
            " gain_db_x10 = :gainDbX10, updated_at = :updatedAt WHERE id = :id",
    )
    suspend fun updateParams(
        id: String,
        fadeInMs: Int,
        fadeOutMs: Int,
        gainDbX10: Int,
        updatedAt: Long,
    )

    // UX12 §2: the equalizer is its own parameter group — a partial update that
    // writes only the eq columns (DS3 §1.1), never the fade/gain ones.
    @Query(
        "UPDATE tiles SET eq_db_x10_0 = :eq0, eq_db_x10_1 = :eq1," +
            " eq_db_x10_2 = :eq2, eq_db_x10_3 = :eq3, eq_db_x10_4 = :eq4," +
            " eq_db_x10_5 = :eq5, eq_db_x10_6 = :eq6," +
            " updated_at = :updatedAt WHERE id = :id",
    )
    suspend fun updateEq(
        id: String,
        eq0: Int,
        eq1: Int,
        eq2: Int,
        eq3: Int,
        eq4: Int,
        eq5: Int,
        eq6: Int,
        updatedAt: Long,
    )

    @Query("SELECT COUNT(*) FROM tiles")
    suspend fun count(): Int

    @Query("DELETE FROM tiles")
    suspend fun deleteAll()
}

/** Data access for the `waveform_peaks` table (U2). One row per file. */
@Dao
interface WaveformPeaksCacheDao {

    @Query("SELECT * FROM waveform_peaks WHERE audio_uri = :uri LIMIT 1")
    suspend fun find(uri: String): WaveformPeaksCacheEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: WaveformPeaksCacheEntity)

    @Query("DELETE FROM waveform_peaks")
    suspend fun deleteAll()
}

/**
 * Room database (3.7). Version 1 holds the `tiles` table; version 2 historically
 * added `loudness_cache` (P5, now dropped — [AppMigrations.V1_TO_V2] is a no-op);
 * version 3 adds the `waveform_peaks` table (U2) via [AppMigrations.V2_TO_V3];
 * version 4 adds the photo-transform columns (UX2 §3.2.5) via
 * [AppMigrations.V3_TO_V4]; version 5 adds the per-tile fade/gain columns and
 * drops `loudness_cache` (UX3 §1) via [AppMigrations.V4_TO_V5]; version 6
 * replaces the `gender` column with `color_key` (UX4 §2.1) via
 * [AppMigrations.V5_TO_V6]; version 7 reduces the palette keys to four
 * (DS1 §2.3) via [AppMigrations.V6_TO_V7]; version 8 adds the five equalizer
 * columns (UX12 §2) via [AppMigrations.V7_TO_V8]; version 9 adds two more
 * equalizer columns (EQ2 — seven bands) via [AppMigrations.V8_TO_V9]. The
 * in-memory test database is created straight at the current version.
 */
@Database(
    entities = [TileEntity::class, WaveformPeaksCacheEntity::class],
    version = 9,
    exportSchema = true,
)
abstract class AppDatabase : RoomDatabase() {

    abstract fun tiles(): TilesDao

    abstract fun waveformPeaksCache(): WaveformPeaksCacheDao

    companion object {
        const val NAME = "partypad.db"
    }
}
