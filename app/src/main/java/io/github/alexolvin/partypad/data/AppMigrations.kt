package io.github.alexolvin.partypad.data

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * Room schema migrations (P5). Kept out of [AppDatabase] on purpose: an
 * anonymous `Migration` object inside the `@Database` companion made KSP's
 * Room processor fail the whole database element with `MissingType`, so the
 * migrations live here, in a file Room never processes.
 */
object AppMigrations {

    /**
     * v7 → v8 (UX12 §2): the five per-band equalizer columns join `tiles`,
     * one INTEGER per band (band order = Tunables.eqBandFreqsHz), each with
     * 0 (silence) as the default — existing tiles keep sounding byte-identical
     * after the migration. Plain ADD COLUMN ×5: no table rebuild, every other
     * column and the unique position index stay untouched.
     */
    val V7_TO_V8 = object : Migration(7, 8) {
        override fun migrate(db: SupportSQLiteDatabase) {
            (0 until 5).forEach { band ->
                db.execSQL(
                    "ALTER TABLE `tiles` ADD COLUMN `eq_db_x10_$band` INTEGER NOT NULL DEFAULT 0",
                )
            }
        }
    }

    /**
     * v8 → v9 (EQ2, owner request 2026-12-19): the equalizer grows from five
     * to seven bands — bands 5–6 join `tiles` as two more per-band columns
     * with 0 (silence) as the default. Plain ADD COLUMN ×2: no table rebuild,
     * the existing columns and the unique position index stay untouched.
     */
    val V8_TO_V9 = object : Migration(8, 9) {
        override fun migrate(db: SupportSQLiteDatabase) {
            (5 until 7).forEach { band ->
                db.execSQL(
                    "ALTER TABLE `tiles` ADD COLUMN `eq_db_x10_$band` INTEGER NOT NULL DEFAULT 0",
                )
            }
        }
    }

    /**
     * v6 → v7 (DS1 §2.3, owner decision 2026-12-09): the nine-key palette is
     * reduced to four (blue, pink, orange, grey). The pre-DS1 keys migrate per
     * the owner table: indigo/violet/teal → blue, red → pink, green → grey;
     * the four surviving keys are untouched. Only `color_key` values change —
     * no schema change, so no table rebuild is needed.
     */
    val V6_TO_V7 = object : Migration(6, 7) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                "UPDATE `tiles` SET `color_key` = CASE `color_key` " +
                    "WHEN 'indigo' THEN 'blue' WHEN 'violet' THEN 'blue' WHEN 'teal' THEN 'blue' " +
                    "WHEN 'red' THEN 'pink' WHEN 'green' THEN 'grey' " +
                    "ELSE `color_key` END",
            )
        }
    }

    /**
     * v5 → v6 (UX4 §2.1): the `gender` column is replaced by `color_key`
     * (MALE→blue, FEMALE→pink, NONE→grey, anything else→grey). minSdk 29 ships
     * a SQLite without `ALTER TABLE … DROP COLUMN` (3.35+ only), so the step
     * rebuilds the table and recreates the unique position index.
     */
    val V5_TO_V6 = object : Migration(5, 6) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                "CREATE TABLE `tiles_v6` (" +
                    "`id` TEXT NOT NULL, `position` INTEGER NOT NULL, `name` TEXT NOT NULL, " +
                    "`color_key` TEXT NOT NULL, `photo_path` TEXT, `audio_uri` TEXT, " +
                    "`audio_display_name` TEXT, `audio_duration_ms` INTEGER, `start_ms` INTEGER, " +
                    "`end_ms` INTEGER, `photo_scale` REAL NOT NULL, `photo_offset_x` REAL NOT NULL, " +
                    "`photo_offset_y` REAL NOT NULL, `fade_in_ms` INTEGER NOT NULL, " +
                    "`fade_out_ms` INTEGER NOT NULL, `gain_db_x10` INTEGER NOT NULL, " +
                    "`updated_at` INTEGER NOT NULL, PRIMARY KEY(`id`))",
            )
            db.execSQL(
                "INSERT INTO `tiles_v6` (`id`, `position`, `name`, `color_key`, `photo_path`, " +
                    "`audio_uri`, `audio_display_name`, `audio_duration_ms`, `start_ms`, `end_ms`, " +
                    "`photo_scale`, `photo_offset_x`, `photo_offset_y`, `fade_in_ms`, `fade_out_ms`, " +
                    "`gain_db_x10`, `updated_at`) " +
                    "SELECT `id`, `position`, `name`, " +
                    "CASE `gender` WHEN 'MALE' THEN 'blue' WHEN 'FEMALE' THEN 'pink' ELSE 'grey' END, " +
                    "`photo_path`, `audio_uri`, `audio_display_name`, `audio_duration_ms`, `start_ms`, " +
                    "`end_ms`, `photo_scale`, `photo_offset_x`, `photo_offset_y`, `fade_in_ms`, " +
                    "`fade_out_ms`, `gain_db_x10`, `updated_at` FROM `tiles`",
            )
            db.execSQL("DROP TABLE `tiles`")
            db.execSQL("ALTER TABLE `tiles_v6` RENAME TO `tiles`")
            db.execSQL(
                "CREATE UNIQUE INDEX IF NOT EXISTS `index_tiles_position` ON `tiles` (`position`)",
            )
        }
    }

    /**
     * v4 → v5 (UX3 §1.4): per-tile fade/gain columns with their defaults; the
     * `loudness_cache` table (P5) is dropped — the per-tile gain replaces the
     * P5 loudness pass. The old global `fadeSeconds` setting is NOT carried
     * into the tiles (no published users).
     */
    val V4_TO_V5 = object : Migration(4, 5) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE `tiles` ADD COLUMN `fade_in_ms` INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE `tiles` ADD COLUMN `fade_out_ms` INTEGER NOT NULL DEFAULT 2000")
            db.execSQL("ALTER TABLE `tiles` ADD COLUMN `gain_db_x10` INTEGER NOT NULL DEFAULT 0")
            db.execSQL("DROP TABLE IF EXISTS `loudness_cache`")
        }
    }

    /** v3 (+ `waveform_peaks`) → v4 (+ photo transform columns, UX2 §3.2.5). */
    val V3_TO_V4 = object : Migration(3, 4) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE `tiles` ADD COLUMN `photo_scale` REAL NOT NULL DEFAULT 1")
            db.execSQL("ALTER TABLE `tiles` ADD COLUMN `photo_offset_x` REAL NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE `tiles` ADD COLUMN `photo_offset_y` REAL NOT NULL DEFAULT 0")
        }
    }

    /** v2 (+ `loudness_cache`) → v3 (+ `waveform_peaks`, U2): CREATE matches v3. */
    val V2_TO_V3 = object : Migration(2, 3) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `waveform_peaks` (" +
                    "`audio_uri` TEXT NOT NULL, " +
                    "`file_size` INTEGER NOT NULL, " +
                    "`last_modified` INTEGER NOT NULL, " +
                    "`peaks_version` INTEGER NOT NULL, " +
                    "`bin_count` INTEGER NOT NULL, " +
                    "`mins` BLOB NOT NULL, " +
                    "`maxs` BLOB NOT NULL, " +
                    "`computed_at` INTEGER NOT NULL, " +
                    "PRIMARY KEY(`audio_uri`))",
            )
        }
    }

    /**
     * v1 (`tiles`) → v2 (+ `loudness_cache`): historically this created the
     * P5 loudness table. UX3 §1 removes the feature and V4_TO_V5 drops the
     * table, so the step is a documented no-op — keeping it preserves the
     * contiguous 1→5 chain Room requires for very old installs.
     */
    val V1_TO_V2 = object : Migration(1, 2) {
        override fun migrate(db: SupportSQLiteDatabase) {
            // No-op: `loudness_cache` is never recreated; V4_TO_V5 drops it.
        }
    }
}