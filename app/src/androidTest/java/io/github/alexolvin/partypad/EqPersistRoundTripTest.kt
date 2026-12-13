package io.github.alexolvin.partypad

import android.content.Context
import androidx.room.withTransaction
import androidx.test.core.app.ApplicationProvider
import io.github.alexolvin.partypad.config.Tunables
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.zip.ZipFile
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

/**
 * EQ persistence round-trip (owner report 2026-12-13: «параметры эквалайзера
 * не импортируются — или не сохраняются, или игнорируются при импорте»).
 *
 * [PpadBackupTest]'s RowSig predates UX12 and never compares the eq columns,
 * so this test is the device-side proof for both directions:
 *  1. the editor's write path (`TileRepository.updateEq`) and the full-row
 *     `save()` must carry the five bands through Room and back;
 *  2. a full `.ppad` export must put the arrays into `manifest.json`
 *     (`eq_db_x10`) and the import must bring them back into the store.
 */
class EqPersistRoundTripTest {

    private val app: TestApp = ApplicationProvider.getApplicationContext()
    private val ctx: Context = app
    private val container get() = app.container

    @Before
    fun cleanState() {
        listOf("photos", "tracks", "audio-src", "export").forEach {
            File(ctx.filesDir, it).deleteRecursively()
        }
        File(ctx.cacheDir, "ppad-extract").deleteRecursively()
        ctx.cacheDir.listFiles { f -> f.name.startsWith("ppad-stage") }?.forEach { it.delete() }
    }

    @Test
    fun eqRoomPersistRoundTrip() = runBlocking {
        val c = container
        P2Setup.populate()
        val eq0 = listOf(120, -120, 60, -60, 5)
        val eq1 = listOf(0, 0, 0, 0, -120)
        val zero = List(Tunables.eqBandCount) { Tunables.eqDefaultDbX10 }

        c.tileRepository.updateEq(c.tileRepository.loadAll().first { it.position == 0 }.id, eq0)
        c.tileRepository.save(
            c.tileRepository.loadAll().first { it.position == 1 }.copy(eqDbX10 = eq1),
        )

        val all = c.tileRepository.loadAll()
        assertEquals(eq0, all.first { it.position == 0 }.eqDbX10)
        assertEquals(eq1, all.first { it.position == 1 }.eqDbX10)
        assertEquals(zero, all.first { it.position == 2 }.eqDbX10)
    }

    @Test
    fun eqArchiveRoundTrip() = runBlocking {
        val c = container
        P2Setup.populate()
        val eq0 = listOf(120, -120, 60, -60, 5)
        val eq1 = listOf(0, 0, 0, 0, -120)
        val zero = List(Tunables.eqBandCount) { Tunables.eqDefaultDbX10 }

        c.tileRepository.loadAll().forEach { t ->
            when (t.position) {
                0 -> c.tileRepository.updateEq(t.id, eq0)
                1 -> c.tileRepository.updateEq(t.id, eq1)
            }
        }
        val ppad = File(File(ctx.filesDir, "export").apply { mkdirs() }, "eq-roundtrip.ppad")
        c.ppadBackup.exportToStream(FileOutputStream(ppad)) { _, _ -> }

        // The manifest must carry the arrays verbatim.
        val manifest = ZipFile(ppad).use { zip ->
            zip.getInputStream(zip.getEntry("manifest.json"))
                .use { JSONObject(String(it.readBytes(), Charsets.UTF_8)) }
        }
        assertEquals(Tunables.ppadFormatVersion, manifest.getInt("format_version"))
        val tiles = manifest.getJSONArray("tiles")
        val byPos = (0 until tiles.length()).associate { i ->
            val o = tiles.getJSONObject(i)
            o.getInt("position") to o
        }
        assertEquals(eq0, eqArray(checkNotNull(byPos[0])))
        assertEquals(eq1, eqArray(checkNotNull(byPos[1])))
        assertEquals(zero, eqArray(checkNotNull(byPos[2])))

        // Wipe the rows, import, the bands must come back.
        c.database.withTransaction { c.database.tiles().deleteAll() }
        val rows = c.ppadBackup.importFromStream(FileInputStream(ppad))
        assertEquals(Tunables.totalTiles, rows)
        val after = c.tileRepository.loadAll()
        assertEquals(eq0, after.first { it.position == 0 }.eqDbX10)
        assertEquals(eq1, after.first { it.position == 1 }.eqDbX10)
        assertEquals(zero, after.first { it.position == 2 }.eqDbX10)
    }

    private fun eqArray(o: JSONObject): List<Int> {
        val arr = o.getJSONArray("eq_db_x10")
        return (0 until arr.length()).map { arr.optInt(it) }
    }
}