package io.github.alexolvin.partypad

import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.alexolvin.partypad.data.AppMigrations
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * DS1 §2.3 (Room half): the v6→v7 migration rewrites the legacy colour keys of
 * the nine-colour palette onto the new four, exactly as the owner's table:
 * indigo/violet/teal → blue, red → pink, green → grey; unknown keys stay as
 * they are (the import path maps them through [io.github.alexolvin.partypad.
 * domain.TileColor.fromKey] instead). Mirrors [Ux4MigrationTest]: a plain
 * file-backed DB with the migration run by hand.
 */
@RunWith(AndroidJUnit4::class)
class Ds1ColorMigrationTest {

    @Test
    fun v6ToV7RewritesLegacyColorKeys() {
        val context = ApplicationProvider.getApplicationContext<TestApp>()
        val file = File(context.cacheDir, "ds1-color-migration.db")
        file.delete()
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(file.absolutePath)
                .callback(
                    object : SupportSQLiteOpenHelper.Callback(6) {
                        override fun onCreate(db: androidx.sqlite.db.SupportSQLiteDatabase) = Unit

                        // Never hit: the file is deleted before open, so only
                        // onCreate runs; the migration is applied by hand.
                        override fun onUpgrade(
                            db: androidx.sqlite.db.SupportSQLiteDatabase,
                            oldVersion: Int,
                            newVersion: Int,
                        ) = Unit
                    },
                )
                .build(),
        )
        helper.writableDatabase.use { db ->
            // The v6 tiles table shape is wider; the migration touches only
            // `color_key`, so the two columns suffice here.
            db.execSQL("CREATE TABLE `tiles` (`id` TEXT NOT NULL, `color_key` TEXT NOT NULL)")
            val legacy = listOf(
                "indigo", "violet", "teal", "red", "green", "blue", "pink", "orange", "grey",
            )
            legacy.forEachIndexed { i, key ->
                db.execSQL("INSERT INTO `tiles` VALUES ('t$i', '$key')")
            }
            AppMigrations.V6_TO_V7.migrate(db)
            val rows = db.query("SELECT `id`, `color_key` FROM `tiles` ORDER BY `id`")
                .use { c ->
                    val out = mutableListOf<Pair<String, String>>()
                    while (c.moveToNext()) out += c.getString(0) to c.getString(1)
                    out
                }
            assertEquals(
                listOf(
                    "t0" to "blue", "t1" to "blue", "t2" to "blue", "t3" to "pink",
                    "t4" to "grey", "t5" to "blue", "t6" to "pink", "t7" to "orange",
                    "t8" to "grey",
                ),
                rows,
            )
        }
    }
}