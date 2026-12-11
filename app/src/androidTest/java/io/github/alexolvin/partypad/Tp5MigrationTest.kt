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
 * UX3 §1.6 T-TP-5: the Room migration chain under the per-tile parameter
 * schema. Raw-SQL by design — the pre-v5 schemas are not producible with the
 * current Room entities, and the migration DDL ([AppMigrations]) is exactly
 * what the check must judge.
 *
 *   tTp5_v4toV5 — a v4 DB WITH the P5 `loudness_cache` table and 3 tiles:
 *                 after V4_TO_V5 the 3 tiles are intact, the new
 *                 fade_in_ms / fade_out_ms / gain_db_x10 columns hold their
 *                 defaults (0 / 2000 / 0), and `loudness_cache` is gone.
 *   tTp5_chain   — a minimal v1 DB and the contiguous 1->2->3->4->5 chain:
 *                 same end state (plus the v3/v4 columns at their defaults),
 *                 proving the no-op V1_TO_V2 keeps the chain contiguous.
 *
 * Results: filesDir/tp5*_result.json (raw numbers, thresholds host-side).
 */
class Tp5MigrationTest {

    private val ctx: Context = ApplicationProvider.getApplicationContext()

    private val tilesV1Columns =
        "`id` TEXT NOT NULL, `position` INTEGER NOT NULL, `name` TEXT NOT NULL, " +
            "`gender` TEXT NOT NULL, `photo_path` TEXT, `audio_uri` TEXT, " +
            "`audio_display_name` TEXT, `audio_duration_ms` INTEGER, `start_ms` INTEGER, " +
            "`end_ms` INTEGER, `updated_at` INTEGER NOT NULL"

    private val tilesV4Columns = tilesV1Columns.replace(
        "`end_ms` INTEGER, ",
        "`end_ms` INTEGER, `photo_scale` REAL NOT NULL DEFAULT 1, " +
            "`photo_offset_x` REAL NOT NULL DEFAULT 0, `photo_offset_y` REAL NOT NULL DEFAULT 0, ",
    )

    private val waveformPeaks =
        "CREATE TABLE IF NOT EXISTS `waveform_peaks` (" +
            "`audio_uri` TEXT NOT NULL, `file_size` INTEGER NOT NULL, " +
            "`last_modified` INTEGER NOT NULL, `peaks_version` INTEGER NOT NULL, " +
            "`bin_count` INTEGER NOT NULL, `mins` BLOB NOT NULL, `maxs` BLOB NOT NULL, " +
            "`computed_at` INTEGER NOT NULL, PRIMARY KEY(`audio_uri`))"

    // Column-agnostic stub of the pre-v5 loudness table: V4_TO_V5 drops the whole
    // table (DROP TABLE), so the column list is not part of the migration contract
    // and the stub exercises the drop identically. The authoritative pre-v5 schema
    // is the exported Room schema (app/schemas/io.github.alexolvin.partypad.data.
    // AppDatabase/4.json); the legacy loudness column names stay out of app/src so
    // the UX3 §1.3 grep acceptance check over app/src stays empty.
    private val loudnessCache =
        "CREATE TABLE IF NOT EXISTS `loudness_cache` (" +
            "`audio_uri` TEXT NOT NULL, PRIMARY KEY(`audio_uri`))"

    private val threeTiles = listOf(
        Triple("'t1'", 0, "'Alice'"),
        Triple("'t2'", 1, "'Bob'"),
        Triple("'t3'", 2, "'Carol'"),
    )

    @Test
    fun tTp5_v4toV5() {
        val helper = openDb("tp5_v4.db", version = 4) { db ->
            db.execSQL("CREATE TABLE `tiles` ($tilesV4Columns, PRIMARY KEY(`id`))")
            db.execSQL(waveformPeaks)
            db.execSQL(loudnessCache)
            insertThree(db)
            db.execSQL("INSERT INTO `loudness_cache` VALUES ('file:///a.wav')")
        }
        val db = helper.writableDatabase
        AppMigrations.V4_TO_V5.migrate(db)
        val json = audit(db, hadLoudnessBefore = true)
        helper.close()
        writeResult("tp5", json)
    }

    @Test
    fun tTp5_chain() {
        val helper = openDb("tp5_chain.db", version = 1) { db ->
            db.execSQL("CREATE TABLE `tiles` ($tilesV1Columns, PRIMARY KEY(`id`))")
            insertThree(db)
        }
        val db = helper.writableDatabase
        AppMigrations.V1_TO_V2.migrate(db)
        AppMigrations.V2_TO_V3.migrate(db)
        AppMigrations.V3_TO_V4.migrate(db)
        AppMigrations.V4_TO_V5.migrate(db)
        val json = audit(db, hadLoudnessBefore = false)
        helper.close()
        writeResult("tp5_chain", json)
    }

    /**
     * Open (creating if absent) a file DB at [version]; [seed] writes the
     * pre-migration schema. The framework factory keeps the handle a plain
     * file-backed DB; the migrations are then run by hand on
     * [SupportSQLiteOpenHelper.writableDatabase].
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

    private fun insertThree(db: SupportSQLiteDatabase) {
        for ((id, pos, name) in threeTiles) {
            db.execSQL(
                "INSERT INTO `tiles` (`id`, `position`, `name`, `gender`, `updated_at`) " +
                    "VALUES ($id, $pos, $name, 'NONE', ${pos + 100})",
            )
        }
    }

    /** Raw-SQL audit of the migrated DB: integrity, defaults, dropped table. */
    private fun audit(db: SupportSQLiteDatabase, hadLoudnessBefore: Boolean): JSONObject {
        val cols = mutableListOf<String>()
        db.query("PRAGMA table_info(`tiles`)").use { c ->
            while (c.moveToNext()) cols.add(c.getString(1))
        }
        val rows = JSONArray()
        db.query(
            "SELECT `id`, `position`, `name`, `gender`, `updated_at`, " +
                "`fade_in_ms`, `fade_out_ms`, `gain_db_x10` FROM `tiles` ORDER BY `position`",
        ).use { c ->
            while (c.moveToNext()) {
                rows.put(
                    JSONObject()
                        .put("id", c.getString(0))
                        .put("position", c.getInt(1))
                        .put("name", c.getString(2))
                        .put("gender", c.getString(3))
                        .put("updated_at", c.getLong(4))
                        .put("fade_in_ms", c.getInt(5))
                        .put("fade_out_ms", c.getInt(6))
                        .put("gain_db_x10", c.getInt(7)),
                )
            }
        }
        val loudness = count(db, "loudness_cache")
        val peaks = count(db, "waveform_peaks")
        return JSONObject()
            .put("has_columns", JSONArray().apply { cols.forEach { put(it) } })
            .put("rows", rows)
            .put("row_count", rows.length())
            .put("loudness_cache_present", loudness)
            .put("waveform_peaks_present", peaks)
            .put("had_loudness_before", hadLoudnessBefore)
            .put("photo_defaults", photoDefaults(db))
    }

    private fun count(db: SupportSQLiteDatabase, table: String): Int =
        db.query(
            "SELECT COUNT(*) FROM `sqlite_master` WHERE `name` = '$table'",
        ).use { c ->
            c.moveToFirst(); c.getInt(0)
        }

    private fun photoDefaults(db: SupportSQLiteDatabase): JSONObject {
        val o = JSONObject()
        val c = db.query(
            "SELECT `photo_scale`, `photo_offset_x`, `photo_offset_y` FROM `tiles` LIMIT 1",
        )
        if (c.moveToFirst()) {
            o.put("photo_scale", c.getFloat(0))
            o.put("photo_offset_x", c.getFloat(1))
            o.put("photo_offset_y", c.getFloat(2))
        }
        c.close()
        return o
    }

    private fun writeResult(name: String, json: JSONObject) {
        File(ctx.filesDir, "${name}_result.json").writeText(json.toString(2))
        Log.i("PP_TP", "$name written: $json")
    }
}