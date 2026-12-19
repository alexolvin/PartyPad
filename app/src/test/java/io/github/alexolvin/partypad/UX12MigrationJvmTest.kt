package io.github.alexolvin.partypad

import android.app.Application
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import io.github.alexolvin.partypad.config.Tunables
import io.github.alexolvin.partypad.data.AppMigrations
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * UX12 §2/§3 + EQ2: the v7 → v8 → v9 migrations on the host JVM (Robolectric),
 * mirroring [Ux4MigrationTest]'s raw-SQL pattern — the v7 schema is seeded by
 * hand (exported Room schema 7.json) and [AppMigrations.V7_TO_V8] and
 * [AppMigrations.V8_TO_V9] are applied by hand, because the pre-v8 schema is
 * not producible with the current Room entities.
 *
 * The task's check: after the migrations every existing tile field is UNCHANGED
 * and the seven `eq_db_x10_N` columns (bands 0–4 via v7→v8, bands 5–6 via
 * v8→v9) hold the zero default; a second test pins that v8→v9 keeps the five
 * old bands' values and zeroes only the two new ones.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class UX12MigrationJvmTest {

    private val ctx: Application = ApplicationProvider.getApplicationContext()

    /** The v7 `tiles` schema (exported Room schema 7.json). */
    private val tilesV7Columns =
        "`id` TEXT NOT NULL, `position` INTEGER NOT NULL, `name` TEXT NOT NULL, " +
            "`color_key` TEXT NOT NULL, `photo_path` TEXT, `audio_uri` TEXT, " +
            "`audio_display_name` TEXT, `audio_duration_ms` INTEGER, `start_ms` INTEGER, " +
            "`end_ms` INTEGER, `photo_scale` REAL NOT NULL, `photo_offset_x` REAL NOT NULL, " +
            "`photo_offset_y` REAL NOT NULL, `fade_in_ms` INTEGER NOT NULL, " +
            "`fade_out_ms` INTEGER NOT NULL, `gain_db_x10` INTEGER NOT NULL, " +
            "`updated_at` INTEGER NOT NULL"

    /** Three tiles with non-default values — the «everything preserved» check.
     * String values are stored RAW here; [insertTilesV7] quotes them for SQL
     * and the assertions compare the raw seed against the value read back. */
    private val threeTiles = listOf(
        TileSeed("t1", 0, "Alice", "blue", "photos/a.jpg", "file:///a.wav",
            "a.wav", 4000, 100, 3000, 1.5f, 0.1f, -0.2f, 300, 1500, 25, 100),
        TileSeed("t2", 1, "Bob", "pink", null, "file:///b.flac",
            "b.flac", 5000, 0, 5000, 2.0f, -0.3f, 0.4f, 0, 2000, -30, 101),
        TileSeed("t3", 2, "Carol", "grey", null, null,
            null, null, null, null, 1.0f, 0f, 0f, 1000, 0, 0, 102),
    )

    private data class TileSeed(
        val id: String, val position: Int, val name: String, val colorKey: String,
        val photoPath: String?, val audioUri: String?, val audioName: String?,
        val durationMs: Int?, val startMs: Int?, val endMs: Int?,
        val photoScale: Float, val photoOffsetX: Float, val photoOffsetY: Float,
        val fadeInMs: Int, val fadeOutMs: Int, val gainDbX10: Int, val updatedAt: Long,
    )

    /** The v8 `tiles` schema — the v7 schema plus the five EQ columns. */
    private val tilesV8Columns =
        tilesV7Columns +
            ", `eq_db_x10_0` INTEGER NOT NULL DEFAULT 0, " +
            "`eq_db_x10_1` INTEGER NOT NULL DEFAULT 0, " +
            "`eq_db_x10_2` INTEGER NOT NULL DEFAULT 0, " +
            "`eq_db_x10_3` INTEGER NOT NULL DEFAULT 0, " +
            "`eq_db_x10_4` INTEGER NOT NULL DEFAULT 0"

    /** Three v8 tiles with non-zero EQ on the five old bands — the
     *  «old bands preserved, new bands zero» check for [AppMigrations.V8_TO_V9]. */
    private val threeTilesV8 = listOf(
        TileV8Seed("t1", 0, "Alice", "blue", listOf(10, -20, 30, -40, 50), 100),
        TileV8Seed("t2", 1, "Bob", "pink", listOf(-15, 25, -35, 45, -55), 101),
        TileV8Seed("t3", 2, "Carol", "grey", listOf(0, 0, 0, 0, 0), 102),
    )

    private data class TileV8Seed(
        val id: String, val position: Int, val name: String, val colorKey: String,
        val eqDbX10: List<Int>, val updatedAt: Long,
    )

    @Test
    fun v7ToV9KeepsEveryFieldAndZeroesEq() {
        val helper = openDb("ux12_v7.db", version = 7) { db ->
            db.execSQL("CREATE TABLE `tiles` ($tilesV7Columns, PRIMARY KEY(`id`))")
            db.execSQL(
                "CREATE UNIQUE INDEX IF NOT EXISTS `index_tiles_position` " +
                    "ON `tiles` (`position`)",
            )
            insertTilesV7(db)
        }
        val db = helper.writableDatabase
        // EQ2: the real upgrade path runs BOTH equalizer migrations — v7→v8
        // adds bands 0–4, v8→v9 adds bands 5–6.
        AppMigrations.V7_TO_V8.migrate(db)
        AppMigrations.V8_TO_V9.migrate(db)

        // All seven EQ columns exist.
        val cols = mutableListOf<String>()
        db.query("PRAGMA table_info(`tiles`)").use { c ->
            while (c.moveToNext()) cols.add(c.getString(1))
        }
        for (band in 0 until Tunables.eqBandCount) {
            assertTrue("eq_db_x10_$band missing after migration", cols.contains("eq_db_x10_$band"))
        }

        // Every v7 field preserved per row, EQ at the zero default.
        val rows = mutableListOf<Array<Any?>>()
        db.query(
            "SELECT `id`, `position`, `name`, `color_key`, `photo_path`, `audio_uri`, " +
                "`audio_display_name`, `audio_duration_ms`, `start_ms`, `end_ms`, " +
                "`photo_scale`, `photo_offset_x`, `photo_offset_y`, `fade_in_ms`, " +
                "`fade_out_ms`, `gain_db_x10`, `updated_at`, `eq_db_x10_0`, `eq_db_x10_1`, " +
                "`eq_db_x10_2`, `eq_db_x10_3`, `eq_db_x10_4`, `eq_db_x10_5`, `eq_db_x10_6` " +
                "FROM `tiles` ORDER BY `position`",
        ).use { c ->
            while (c.moveToNext()) {
                rows.add(
                    Array(24) { i ->
                        when (i) {
                            0, 2, 3 -> c.getString(i)
                            4, 5, 6 -> if (c.isNull(i)) null else c.getString(i)
                            7, 8, 9 -> if (c.isNull(i)) null else c.getLong(i)
                            10, 11, 12 -> c.getFloat(i)
                            else -> c.getLong(i)
                        }
                    },
                )
            }
        }
        assertEquals(threeTiles.size, rows.size)
        rows.forEachIndexed { rowIdx, row ->
            val seed = threeTiles[rowIdx]
            assertEquals(seed.id, row[0])
            assertEquals(seed.position.toLong(), row[1])
            assertEquals(seed.name, row[2])
            assertEquals(seed.colorKey, row[3])
            assertEquals(seed.photoPath, row[4])
            assertEquals(seed.audioUri, row[5])
            assertEquals(seed.audioName, row[6])
            assertEquals(seed.durationMs?.toLong(), row[7])
            assertEquals(seed.startMs?.toLong(), row[8])
            assertEquals(seed.endMs?.toLong(), row[9])
            assertEquals(seed.photoScale, row[10])
            assertEquals(seed.photoOffsetX, row[11])
            assertEquals(seed.photoOffsetY, row[12])
            assertEquals(seed.fadeInMs.toLong(), row[13])
            assertEquals(seed.fadeOutMs.toLong(), row[14])
            assertEquals(seed.gainDbX10.toLong(), row[15])
            assertEquals(seed.updatedAt, row[16])
            for (band in 0 until Tunables.eqBandCount) {
                assertEquals(
                    "tile ${seed.id} band $band must start at zero",
                    Tunables.eqDefaultDbX10.toLong(),
                    row[17 + band],
                )
            }
        }

        // The unique position index survived the ALTER TABLEs.
        db.query(
            "SELECT `sql` FROM `sqlite_master` WHERE `name` = 'index_tiles_position'",
        ).use { c ->
            assertTrue("unique position index lost", c.moveToFirst())
        }
        helper.close()
    }

    @Test
    fun v8ToV9KeepsTheFiveOldBandsAndZeroesTheNew() {
        val helper = openDb("ux12_v8.db", version = 8) { db ->
            db.execSQL("CREATE TABLE `tiles` ($tilesV8Columns, PRIMARY KEY(`id`))")
            db.execSQL(
                "CREATE UNIQUE INDEX IF NOT EXISTS `index_tiles_position` " +
                    "ON `tiles` (`position`)",
            )
            insertTilesV8(db)
        }
        val db = helper.writableDatabase
        AppMigrations.V8_TO_V9.migrate(db)

        val cols = mutableListOf<String>()
        db.query("PRAGMA table_info(`tiles`)").use { c ->
            while (c.moveToNext()) cols.add(c.getString(1))
        }
        for (band in 0 until Tunables.eqBandCount) {
            assertTrue("eq_db_x10_$band missing after migration", cols.contains("eq_db_x10_$band"))
        }

        // The five old bands keep their values; the two new bands are zero.
        val rows = mutableListOf<Array<Any?>>()
        db.query(
            "SELECT `id`, `eq_db_x10_0`, `eq_db_x10_1`, `eq_db_x10_2`, `eq_db_x10_3`, " +
                "`eq_db_x10_4`, `eq_db_x10_5`, `eq_db_x10_6` FROM `tiles` ORDER BY `position`",
        ).use { c ->
            while (c.moveToNext()) {
                rows.add(Array(8) { i -> if (i == 0) c.getString(i) else c.getLong(i) })
            }
        }
        assertEquals(threeTilesV8.size, rows.size)
        rows.forEachIndexed { rowIdx, row ->
            val seed = threeTilesV8[rowIdx]
            assertEquals(seed.id, row[0])
            for (b in seed.eqDbX10.indices) {
                assertEquals(
                    "tile ${seed.id} band $b must keep its value",
                    seed.eqDbX10[b].toLong(),
                    row[1 + b],
                )
            }
            for (b in seed.eqDbX10.size until Tunables.eqBandCount) {
                assertEquals(
                    "tile ${seed.id} band $b must start at zero",
                    Tunables.eqDefaultDbX10.toLong(),
                    row[1 + b],
                )
            }
        }

        // The unique position index survived the ALTER TABLEs.
        db.query(
            "SELECT `sql` FROM `sqlite_master` WHERE `name` = 'index_tiles_position'",
        ).use { c ->
            assertTrue("unique position index lost", c.moveToFirst())
        }
        helper.close()
    }

    private fun openDb(
        name: String,
        version: Int,
        seed: (SupportSQLiteDatabase) -> Unit,
    ): SupportSQLiteOpenHelper {
        val f = ctx.getDatabasePath(name)
        f.parentFile?.mkdirs()
        if (f.exists()) f.delete()
        return FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(ctx)
                .name(f.absolutePath)
                .callback(
                    object : SupportSQLiteOpenHelper.Callback(version) {
                        override fun onCreate(db: SupportSQLiteDatabase) = seed(db)

                        override fun onUpgrade(
                            db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int,
                        ) = Unit
                    },
                )
                .build(),
        )
    }

    private fun insertTilesV7(db: SupportSQLiteDatabase) {
        for (t in threeTiles) {
            db.execSQL(
                "INSERT INTO `tiles` (`id`, `position`, `name`, `color_key`, `photo_path`, " +
                    "`audio_uri`, `audio_display_name`, `audio_duration_ms`, `start_ms`, " +
                    "`end_ms`, `photo_scale`, `photo_offset_x`, `photo_offset_y`, " +
                    "`fade_in_ms`, `fade_out_ms`, `gain_db_x10`, `updated_at`) " +
                    "VALUES (${strLit(t.id)}, ${t.position}, ${strLit(t.name)}, " +
                    "${strLit(t.colorKey)}, ${strLit(t.photoPath)}, ${strLit(t.audioUri)}, " +
                    "${strLit(t.audioName)}, ${t.durationMs ?: "NULL"}, " +
                    "${t.startMs ?: "NULL"}, ${t.endMs ?: "NULL"}, ${t.photoScale}, " +
                    "${t.photoOffsetX}, ${t.photoOffsetY}, ${t.fadeInMs}, ${t.fadeOutMs}, " +
                    "${t.gainDbX10}, ${t.updatedAt})",
            )
        }
    }

    private fun insertTilesV8(db: SupportSQLiteDatabase) {
        for (t in threeTilesV8) {
            db.execSQL(
                "INSERT INTO `tiles` (`id`, `position`, `name`, `color_key`, `photo_scale`, " +
                    "`photo_offset_x`, `photo_offset_y`, `fade_in_ms`, `fade_out_ms`, " +
                    "`gain_db_x10`, `updated_at`, `eq_db_x10_0`, `eq_db_x10_1`, " +
                    "`eq_db_x10_2`, `eq_db_x10_3`, `eq_db_x10_4`) " +
                    "VALUES (${strLit(t.id)}, ${t.position}, ${strLit(t.name)}, " +
                    "${strLit(t.colorKey)}, 1.0, 0.0, 0.0, 0, 0, 0, ${t.updatedAt}, " +
                    "${t.eqDbX10[0]}, ${t.eqDbX10[1]}, ${t.eqDbX10[2]}, " +
                    "${t.eqDbX10[3]}, ${t.eqDbX10[4]})",
            )
        }
    }

    /** A SQL string literal — or NULL — for a raw seed value. */
    private fun strLit(v: String?): String =
        if (v == null) "NULL" else "'" + v.replace("'", "''") + "'"
}