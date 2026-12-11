package io.github.alexolvin.partypad

import android.content.Context
import android.util.Log
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import io.github.alexolvin.partypad.data.AppMigrations
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Test
import java.io.File

/**
 * UX4 §2.1 / §5 T-UX4-4 (Room half): the v5→v6 migration that replaces the
 * `gender` column with `color_key`. Raw-SQL by design (same rationale as
 * [Tp5MigrationTest]) — the pre-v6 schema is not producible with the current
 * Room entities, and the migration DDL ([AppMigrations.V5_TO_V6]) is exactly
 * what the check must judge.
 *
 *   tUx4_v5toV6 — a v5 DB with the full v5 `tiles` schema (the `gender` column
 *                 carrying MALE / FEMALE / NONE) plus a populated
 *                 `waveform_peaks` table and 3 tiles with non-default numeric
 *                 columns; after V5_TO_V6 the `gender` column is gone,
 *                 `color_key` holds the §2.1 mapping (MALE→blue, FEMALE→pink,
 *                 NONE→grey), every other column is preserved byte-for-byte,
 *                 the unique position index is recreated and `waveform_peaks`
 *                 survives.
 *   tUx4_chain  — a minimal v1 DB and the contiguous 1→2→3→4→5→6 chain: the
 *                 same end state (numeric columns at their migration defaults),
 *                 proving the whole chain stays contiguous up to v6.
 *
 * Results: filesDir/ux4*_result.json (raw numbers, thresholds host-side).
 */
class Ux4MigrationTest {

    private val ctx: Context = ApplicationProvider.getApplicationContext()

    // The v5 `tiles` schema (exported Room schema 5.json): `gender` present, no
    // `color_key`. Column set/order matches what V5_TO_V6 selects from.
    private val tilesV5Columns =
        "`id` TEXT NOT NULL, `position` INTEGER NOT NULL, `name` TEXT NOT NULL, " +
            "`gender` TEXT NOT NULL, `photo_path` TEXT, `audio_uri` TEXT, " +
            "`audio_display_name` TEXT, `audio_duration_ms` INTEGER, `start_ms` INTEGER, " +
            "`end_ms` INTEGER, `photo_scale` REAL NOT NULL, `photo_offset_x` REAL NOT NULL, " +
            "`photo_offset_y` REAL NOT NULL, `fade_in_ms` INTEGER NOT NULL, " +
            "`fade_out_ms` INTEGER NOT NULL, `gain_db_x10` INTEGER NOT NULL, " +
            "`updated_at` INTEGER NOT NULL"

    // The v1 `tiles` schema (exported Room schema 1.json): no photo/fade columns.
    private val tilesV1Columns =
        "`id` TEXT NOT NULL, `position` INTEGER NOT NULL, `name` TEXT NOT NULL, " +
            "`gender` TEXT NOT NULL, `photo_path` TEXT, `audio_uri` TEXT, " +
            "`audio_display_name` TEXT, `audio_duration_ms` INTEGER, `start_ms` INTEGER, " +
            "`end_ms` INTEGER, `updated_at` INTEGER NOT NULL"

    private val waveformPeaks =
        "CREATE TABLE IF NOT EXISTS `waveform_peaks` (" +
            "`audio_uri` TEXT NOT NULL, `file_size` INTEGER NOT NULL, " +
            "`last_modified` INTEGER NOT NULL, `peaks_version` INTEGER NOT NULL, " +
            "`bin_count` INTEGER NOT NULL, `mins` BLOB NOT NULL, `maxs` BLOB NOT NULL, " +
            "`computed_at` INTEGER NOT NULL, PRIMARY KEY(`audio_uri`))"

    // §2.1 mapping table: gender -> expected color_key.
    private val genderToColor = mapOf("MALE" to "blue", "FEMALE" to "pink", "NONE" to "grey")

    // 3 tiles, one per legacy gender, with non-default numeric columns so the
    // "everything else preserved" check is meaningful. (id, position, name,
    // gender, photo_scale, fade_in_ms, fade_out_ms, gain_db_x10, updated_at).
    private val threeTiles = listOf(
        TileSeed("'t1'", 0, "'Alice'", "MALE", 1.5f, 300, 1500, 25, 100),
        TileSeed("'t2'", 1, "'Bob'", "FEMALE", 2.0f, 0, 2000, -30, 101),
        TileSeed("'t3'", 2, "'Carol'", "NONE", 1.0f, 0, 0, 0, 102),
    )

    private data class TileSeed(
        val id: String, val position: Int, val name: String, val gender: String,
        val photoScale: Float, val fadeInMs: Int, val fadeOutMs: Int,
        val gainDbX10: Int, val updatedAt: Long,
    )

    @Test
    fun tUx4_v5toV6() {
        val helper = openDb("ux4_v5.db", version = 5) { db ->
            db.execSQL("CREATE TABLE `tiles` ($tilesV5Columns, PRIMARY KEY(`id`))")
            db.execSQL(
                "CREATE UNIQUE INDEX IF NOT EXISTS `index_tiles_position` " +
                    "ON `tiles` (`position`)",
            )
            db.execSQL(waveformPeaks)
            insertTilesV5(db)
            db.execSQL(
                "INSERT INTO `waveform_peaks` (`audio_uri`, `file_size`, `last_modified`, " +
                    "`peaks_version`, `bin_count`, `mins`, `maxs`, `computed_at`) " +
                    "VALUES ('file:///a.wav', 1000, 2000, 1, 8, x'00', x'01', 3000)",
            )
        }
        val db = helper.writableDatabase
        AppMigrations.V5_TO_V6.migrate(db)
        val json = audit(db)
        helper.close()
        writeResult("ux4_v5toV6", json)
    }

    @Test
    fun tUx4_chain() {
        val helper = openDb("ux4_chain.db", version = 1) { db ->
            db.execSQL("CREATE TABLE `tiles` ($tilesV1Columns, PRIMARY KEY(`id`))")
            insertTilesV1(db)
        }
        val db = helper.writableDatabase
        AppMigrations.V1_TO_V2.migrate(db)
        AppMigrations.V2_TO_V3.migrate(db)
        AppMigrations.V3_TO_V4.migrate(db)
        AppMigrations.V4_TO_V5.migrate(db)
        AppMigrations.V5_TO_V6.migrate(db)
        val json = audit(db)
        helper.close()
        writeResult("ux4_chain", json)
    }

    /**
     * Open (creating if absent) a file DB at [version]; [seed] writes the
     * pre-migration schema. Mirrors [Tp5MigrationTest.openDb]: the framework
     * factory keeps the handle a plain file-backed DB and the migrations are
     * then run by hand on [SupportSQLiteOpenHelper.writableDatabase].
     */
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

                        // Never hit: the file is deleted before open, so only
                        // onCreate runs; the migrations are applied by hand.
                        override fun onUpgrade(
                            db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int,
                        ) = Unit
                    },
                )
                .build(),
        )
    }

    /** v5 seed: full v5 schema with non-default numeric columns per gender. */
    private fun insertTilesV5(db: SupportSQLiteDatabase) {
        for (t in threeTiles) {
            db.execSQL(
                "INSERT INTO `tiles` (`id`, `position`, `name`, `gender`, `photo_path`, " +
                    "`audio_uri`, `audio_display_name`, `audio_duration_ms`, `start_ms`, " +
                    "`end_ms`, `photo_scale`, `photo_offset_x`, `photo_offset_y`, " +
                    "`fade_in_ms`, `fade_out_ms`, `gain_db_x10`, `updated_at`) " +
                    "VALUES (${t.id}, ${t.position}, ${t.name}, '${t.gender}', " +
                    "'photos/p.jpg', 'file:///t.wav', 't.wav', 4000, 100, 3000, " +
                    "${t.photoScale}, 0.1, -0.2, ${t.fadeInMs}, ${t.fadeOutMs}, " +
                    "${t.gainDbX10}, ${t.updatedAt})",
            )
        }
    }

    /** v1 seed: only the v1 columns; photo/fade columns arrive via the chain. */
    private fun insertTilesV1(db: SupportSQLiteDatabase) {
        for (t in threeTiles) {
            db.execSQL(
                "INSERT INTO `tiles` (`id`, `position`, `name`, `gender`, `updated_at`) " +
                    "VALUES (${t.id}, ${t.position}, ${t.name}, '${t.gender}', ${t.updatedAt})",
            )
        }
    }

    /**
     * Raw-SQL audit of the migrated DB: the column set (color_key in, gender
     * out), the per-row §2.1 color mapping, preservation of every other column,
     * the recreated unique position index and the surviving waveform_peaks.
     */
    private fun audit(db: SupportSQLiteDatabase): JSONObject {
        val cols = mutableListOf<String>()
        db.query("PRAGMA table_info(`tiles`)").use { c ->
            while (c.moveToNext()) cols.add(c.getString(1))
        }
        val rows = JSONArray()
        db.query(
            "SELECT `id`, `position`, `name`, `color_key`, `photo_path`, `audio_uri`, " +
                "`audio_display_name`, `audio_duration_ms`, `start_ms`, `end_ms`, " +
                "`photo_scale`, `photo_offset_x`, `photo_offset_y`, `fade_in_ms`, " +
                "`fade_out_ms`, `gain_db_x10`, `updated_at` FROM `tiles` ORDER BY `position`",
        ).use { c ->
            while (c.moveToNext()) {
                rows.put(
                    JSONObject()
                        .put("id", c.getString(0))
                        .put("position", c.getInt(1))
                        .put("name", c.getString(2))
                        .put("color_key", c.getString(3))
                        .put("photo_path", c.getString(4))
                        .put("audio_uri", c.getString(5))
                        .put("audio_display_name", c.getString(6))
                        .put("audio_duration_ms", if (c.isNull(7)) JSONObject.NULL else c.getLong(7))
                        .put("start_ms", if (c.isNull(8)) JSONObject.NULL else c.getLong(8))
                        .put("end_ms", if (c.isNull(9)) JSONObject.NULL else c.getLong(9))
                        .put("photo_scale", c.getFloat(10))
                        .put("photo_offset_x", c.getFloat(11))
                        .put("photo_offset_y", c.getFloat(12))
                        .put("fade_in_ms", c.getInt(13))
                        .put("fade_out_ms", c.getInt(14))
                        .put("gain_db_x10", c.getInt(15))
                        .put("updated_at", c.getLong(16)),
                )
            }
        }
        // The unique position index must exist after the rebuild.
        val indexSql = db.query(
            "SELECT `sql` FROM `sqlite_master` WHERE `name` = 'index_tiles_position'",
        ).use { c -> if (c.moveToFirst()) c.getString(0) else null }
        return JSONObject()
            .put("has_columns", JSONArray().apply { cols.forEach { put(it) } })
            .put("gender_column_present", cols.contains("gender"))
            .put("color_key_column_present", cols.contains("color_key"))
            .put("rows", rows)
            .put("row_count", rows.length())
            .put("unique_index_sql", indexSql ?: JSONObject.NULL)
            .put("waveform_peaks_present", count(db, "waveform_peaks"))
            .put("gender_to_color", JSONObject().apply {
                genderToColor.forEach { (g, col) -> put(g, col) }
            })
    }

    private fun count(db: SupportSQLiteDatabase, table: String): Int =
        db.query(
            "SELECT COUNT(*) FROM `sqlite_master` WHERE `name` = '$table'",
        ).use { c ->
            c.moveToFirst(); c.getInt(0)
        }

    private fun writeResult(name: String, json: JSONObject) {
        File(ctx.filesDir, "${name}_result.json").writeText(json.toString(2))
        Log.i("PP_TP", "$name written: $json")
    }
}