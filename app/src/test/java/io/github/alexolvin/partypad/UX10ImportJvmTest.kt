package io.github.alexolvin.partypad

import android.app.Application
import android.net.Uri
import androidx.room.Room
import androidx.room.withTransaction
import androidx.test.core.app.ApplicationProvider
import io.github.alexolvin.partypad.backup.PpadArchive
import io.github.alexolvin.partypad.backup.PpadBackup
import io.github.alexolvin.partypad.backup.PpadErrorKind
import io.github.alexolvin.partypad.backup.PpadException
import io.github.alexolvin.partypad.config.ThemeMode
import io.github.alexolvin.partypad.config.Tunables
import io.github.alexolvin.partypad.data.AppDatabase
import io.github.alexolvin.partypad.data.SettingsDataStore
import io.github.alexolvin.partypad.data.TileRepository
import io.github.alexolvin.partypad.domain.Tile
import io.github.alexolvin.partypad.domain.TileColor
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.security.MessageDigest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.json.JSONArray
import org.json.JSONObject
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * UX10 «Проверка» on the host JVM: the import regression suite of the crash
 * fix (see .handoff/UX10_REPORT.md). Instrumented runs are not required for
 * UX10, so the suite that used to live in androidTest (UX10LegacyFixturesTest
 * and the two tppUx10* cases of PpadBackupTest) runs here against the same
 * assets and the same [PpadBackup] code paths.
 *
 * Fixtures: the REAL `.ppad` archives exported by the OLD builds' own
 * [PpadBackup.exportToStream] (1694cea9 — format_version 1 with `gender`;
 * a96a4cec — format_version 2 with `color_key`; commit hashes and sha256 in
 * evidence/UX10/fixtures/SHA256SUMS.txt). The main fixture is the owner's
 * save file pulled off his S20+; it stays outside the repo (PII) and the test
 * skips when the file is absent.
 *
 * Plus the bad-file defences on real bytes (truncated archive, foreign file,
 * future format_version) and the dying-stream regression: a raw IOException
 * from the source stream must surface as PpadException(IO_FAILED) with the
 * store untouched.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class UX10ImportJvmTest {

    private val ctx: Application = ApplicationProvider.getApplicationContext()

    private val database by lazy {
        Room.inMemoryDatabaseBuilder(ctx, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }
    private val tileRepository by lazy { TileRepository(database) }
    private val settings by lazy { SettingsDataStore(ctx) }
    private val ppadBackup by lazy { PpadBackup(ctx, tileRepository, settings) }

    /** The owner's save file (PII — never committed; test skips when absent). */
    private val ownerFile = File(System.getProperty("user.home") + "/ppad-owner-files/PartyPad-20261212-1644.ppad")

    @Before
    fun cleanState() {
        listOf("photos", "tracks", "audio-src", "export", "bad").forEach {
            File(ctx.filesDir, it).deleteRecursively()
        }
        File(ctx.cacheDir, "ppad-extract").deleteRecursively()
        ctx.cacheDir.listFiles { f -> f.name.startsWith("ppad-stage") }?.forEach { it.delete() }
    }

    /** TestAppContainer.seed(): the 28 known tiles + default grid, one transaction. */
    private suspend fun seed() {
        database.withTransaction {
            database.tiles().deleteAll()
            tileRepository.upsertAll(TestFixtures.knownStore())
        }
        settings.setGridLong(Tunables.gridLongDefault)
        settings.setGridShort(Tunables.gridShortDefault)
    }

    // ---- the v1 (gender) fixture: 1694cea9 ------------------------------------

    @Test
    fun v1FixtureImports() {
        runBlocking {
            seed()
            val rows = ppadBackup.importFromStream(assetStream("ux10-fixture-1694cea9.ppad"))
            assertEquals(Tunables.totalTiles, rows)
            assertSharedSeedContract(TileColor.PINK, TileColor.BLUE, TileColor.GREY)
        }
    }

    // ---- the v2 (color_key) fixture: a96a4cec ---------------------------------

    @Test
    fun v2FixtureImports() {
        runBlocking {
            seed()
            val rows = ppadBackup.importFromStream(assetStream("ux10-fixture-a96a4cec.ppad"))
            assertEquals(Tunables.totalTiles, rows)
            assertSharedSeedContract(TileColor.PINK, TileColor.BLUE, TileColor.TEAL)
        }
    }

    // ---- on-device exports (UX10 supplement, PB5): real old builds on Xiaomi

    @Test
    fun onDeviceV1FixtureImports() {
        val f = onDeviceFile("ux10-fixture-1694cea9.ppad")
        assumeTrue("on-device v1 fixture not present on this host", f != null)
        runBlocking {
            seed()
            val rows = ppadBackup.importFromStream(FileInputStream(f!!))
            assertEquals(Tunables.totalTiles, rows)
            assertSharedSeedContract(TileColor.PINK, TileColor.BLUE, TileColor.GREY)
        }
    }

    @Test
    fun onDeviceV2FixtureImports() {
        val f = onDeviceFile("ux10-fixture-a96a4cec.ppad")
        assumeTrue("on-device v2 fixture not present on this host", f != null)
        runBlocking {
            seed()
            val rows = ppadBackup.importFromStream(FileInputStream(f!!))
            assertEquals(Tunables.totalTiles, rows)
            assertSharedSeedContract(TileColor.PINK, TileColor.BLUE, TileColor.TEAL)
        }
    }

    /**
     * PB5 supplement: the archive a real old build produced on the device must
     * carry the same content as the Robolectric export of the same commit.
     * compared per pair: manifest.json (modulo the export timestamp), the
     * imported tile rows and the imported media bytes.
     */
    @Test
    fun onDevicePairsMatchRobolectricFixtures() {
        runBlocking {
            for ((commit, name) in listOf(
                "1694cea9" to "ux10-fixture-1694cea9.ppad",
                "a96a4cec" to "ux10-fixture-a96a4cec.ppad",
            )) {
                val onDevice = onDeviceFile(name)
                assumeTrue("on-device $name not present on this host", onDevice != null)
                val rowsOn = importSnapshot(onDevice!!)
                val rowsRobo = importSnapshot(assetFile(name))
                val manOn = manifestJson(onDevice)
                val manRobo = manifestJson(assetFile(name))
                assertEquals("manifest differs for $commit", manRobo, manOn)
                assertEquals("imported rows differ for $commit", rowsRobo.first, rowsOn.first)
                assertEquals("imported media differ for $commit", rowsRobo.second, rowsOn.second)
            }
        }
    }

    /**
     * The seed contract shared by both fixtures (see the old builds'
     * FixtureExportTest): tile 0 Аня (photo + mp3 track + full A/D/gain +
     * transform), tile 1 Борис (flac track), tile 2 Вера (A/D/gain only),
     * settings grid 6x3 DARK. The v1 map turns FEMALE/MALE/NONE into
     * pink/blue/grey; the v2 fixture carries the same colours explicitly
     * (the third tile differs: teal there, grey in v1).
     */
    private suspend fun assertSharedSeedContract(
        color0: TileColor,
        color1: TileColor,
        color2: TileColor,
    ) {
        val after = tileRepository.loadAll()
        assertEquals(Tunables.totalTiles, after.size)

        val t0 = after.first { it.position == 0 }
        assertEquals("Аня", t0.name)
        assertEquals(color0, t0.color)
        assertEquals("photos/0.jpg", t0.photoPath)
        assertEquals("metro_cbr.mp3", t0.audioDisplayName)
        assertEquals(2000L, t0.audioDurationMs)
        assertEquals(500L, t0.startMs)
        assertEquals(1500L, t0.endMs)
        assertEquals(300, t0.fadeInMs)
        assertEquals(1500, t0.fadeOutMs)
        assertEquals(25, t0.gainDbX10)
        assertTrue(t0.audioUri!!.endsWith("tracks/0.mp3"))
        // The transform survived the round trip inside the clamp limits.
        assertEquals(2.0f, t0.photoTransform.scale, 0f)
        assertEquals(0.1f, t0.photoTransform.offsetX, 0f)
        assertEquals(-0.05f, t0.photoTransform.offsetY, 0f)
        // The media files are byte-equal to the export sources (the photo is
        // the old build's deterministic writePhoto(seed 11)).
        assertEquals(sha256Bytes(assetBytes("fixtures/metro_cbr.mp3")),
            sha256(File(ctx.filesDir, "tracks/0.mp3")))
        val photoSrc = ByteArray(4096)
        java.util.Random(11L).nextBytes(photoSrc)
        photoSrc[0] = 0xFF.toByte()
        photoSrc[1] = 0xD8.toByte()
        assertEquals(sha256Bytes(photoSrc), sha256(File(ctx.filesDir, "photos/0.jpg")))

        val t1 = after.first { it.position == 1 }
        assertEquals("Борис", t1.name)
        assertEquals(color1, t1.color)
        assertEquals("metro_44k16.flac", t1.audioDisplayName)
        assertEquals(4000L, t1.audioDurationMs)
        assertEquals(0L, t1.startMs)
        assertEquals(4000L, t1.endMs)
        assertEquals(0, t1.fadeInMs)
        assertEquals(5000, t1.fadeOutMs)
        // UX10 clamp: the old build's editor allowed a gain below the current
        // gesture floor (-60 vs -50); the import clamps to the store limits.
        assertEquals(Tunables.gainMinDbX10, t1.gainDbX10)
        assertTrue(t1.audioUri!!.endsWith("tracks/1.flac"))
        assertEquals(sha256Bytes(assetBytes("fixtures/metro_44k16.flac")),
            sha256(File(ctx.filesDir, "tracks/1.flac")))

        val t2 = after.first { it.position == 2 }
        assertEquals("Вера", t2.name)
        assertEquals(color2, t2.color)
        assertEquals(1000, t2.fadeInMs)
        assertEquals(0, t2.fadeOutMs)
        assertEquals(60, t2.gainDbX10)
        assertNull(t2.audioUri)
        assertNull(t2.photoPath)

        // UX12 §2: v1–v2 archives carry no eq_db_x10 — every imported tile's
        // equalizer is the zero default, and the rest of the store stayed at
        // the seeded defaults.
        for (pos in 3 until Tunables.totalTiles) {
            val t = after.first { it.position == pos }
            assertEquals("tile $pos", TileColor.GREY, t.color)
            assertNull(t.audioUri)
        }
        for (t in after) {
            assertEquals(
                "tile ${t.position} eq must be zero after a v1/v2 import",
                List(Tunables.eqBandCount) { Tunables.eqDefaultDbX10 },
                t.eqDbX10,
            )
        }
        // Settings travelled with the archive.
        assertEquals(6, settings.gridLong.first())
        assertEquals(3, settings.gridShort.first())
        assertEquals(ThemeMode.DARK.tag, settings.themeMode.first())
    }

    // ---- the owner's save file (main fixture, PII, stays outside the repo) ----

    @Test
    fun ownerFileImports() {
        assumeTrue("owner save file not present on this host", ownerFile.isFile)
        runBlocking {
            seed()
            val rows = ppadBackup.importFromStream(FileInputStream(ownerFile))
            assertEquals(Tunables.totalTiles, rows)
            val after = tileRepository.loadAll()
            assertEquals((0 until Tunables.totalTiles).toSet(),
                after.map { it.position }.toSet())
            // The owner's save carries media on every tile row position; at
            // least the tracks and photos must have travelled with it.
            assertTrue("no tracks imported", after.any { it.audioUri != null })
            assertTrue("no photos imported", after.any { it.photoPath != null })
            // (Names are not asserted: the owner left some tiles unnamed, and
            // the names are PII anyway.)
        }
    }

    // ---- bad files on real bytes: typed rejection, state untouched ------------

    @Test
    fun truncatedAndForeignAreTypedRejections() {
        runBlocking {
            seed()
            val src = copyFixture("metro_cbr.mp3")
            tileRepository.upsertAll(
                tileRepository.loadAll().map {
                    if (it.position == 0) {
                        it.copy(audioUri = Uri.fromFile(src).toString(),
                            photoPath = "photos/keep.jpg", fadeInMs = 123)
                    } else {
                        it
                    }
                },
            )
            writePhoto("keep.jpg", 77)
            val before = digest()
            val badDir = File(ctx.filesDir, "bad").apply { mkdirs() }

            // 1. The real v1 fixture, cut in half: the central directory is gone.
            val truncated = File(badDir, "truncated.ppad")
            val bytes = assetBytes("ux10-fixture-1694cea9.ppad")
            truncated.writeBytes(bytes.copyOf(bytes.size / 2))
            assertRejected(truncated, PpadErrorKind.INVALID_ARCHIVE, before)

            // 2. A foreign file (JPEG magic) — not a PartyPad archive at all.
            val foreign = File(badDir, "foreign.ppad")
            val jpg = ByteArray(4096)
            jpg[0] = 0xFF.toByte()
            jpg[1] = 0xD8.toByte()
            foreign.writeBytes(jpg)
            assertRejected(foreign, PpadErrorKind.INVALID_ARCHIVE, before)

            // 3. A future format_version.
            val newer = File(badDir, "newer.ppad")
            val doc = JSONObject()
                .put("format", "partypad")
                .put("format_version", Tunables.ppadMaxFormatVersion + 1)
                .put("tiles", JSONArray())
            PpadArchive.build(
                FileOutputStream(newer), doc.toString(), emptyList(),
            )
            assertRejected(newer, PpadErrorKind.NEWER_VERSION, before)

            assertEquals("state changed during rejected imports", before, digest())
        }
    }

    // ---- UX10 regression: raw stream failures are typed; legacy gaps get defaults

    @Test
    fun dyingStreamIsTypedIoFailure() {
        runBlocking {
            seed()
            val before = digest()
            // UX10 regression: a dying source stream (SAF grant expiry, a full
            // cache) threw a raw IOException out of the staging phase; the UI only
            // catches PpadException, so the app crashed. It must now surface as
            // PpadException(IO_FAILED) and leave the store untouched.
            val dying = object : InputStream() {
                override fun read(): Int = throw java.io.IOException("SAF stream died")
                override fun read(b: ByteArray, off: Int, len: Int): Int =
                    throw java.io.IOException("SAF stream died")
            }
            val outcome = runCatching { ppadBackup.importFromStream(dying) }
            assertTrue("import must fail", outcome.isFailure)
            val e = outcome.exceptionOrNull()
            assertTrue("must throw PpadException, got: $e", e is PpadException)
            assertEquals(PpadErrorKind.IO_FAILED, (e as PpadException).kind)
            assertEquals("state changed during failed staging", before, digest())
        }
    }

    @Test
    fun legacyGapsGetDefaults() {
        runBlocking {
            seed()
            // UX10: a document older than the colour/fade era may omit the optional
            // fields entirely; the import must apply the store defaults instead of
            // rejecting the archive.
            val tilesArray = JSONArray()
            for (pos in 0 until Tunables.totalTiles) {
                val o = JSONObject()
                    .put("position", pos)
                    .put("name", "T$pos")
                if (pos == 0) o.put("gender", "MALE")
                o.put("photo", JSONObject.NULL)
                o.put("track", JSONObject.NULL)
                tilesArray.put(o)
            }
            val doc = JSONObject()
                .put("format", "partypad")
                .put("format_version", 1)
                .put("app_version", "test-ux10")
                .put("created_utc", "")
                .put("settings", JSONObject())
                .put("tiles", tilesArray)
            val v1 = File(File(ctx.filesDir, "export").apply { mkdirs() }, "ux10-legacy-gaps.ppad")
            PpadArchive.build(FileOutputStream(v1), doc.toString(), emptyList())

            val rows = ppadBackup.importFromStream(FileInputStream(v1))
            assertEquals(Tunables.totalTiles, rows)
            val after = tileRepository.loadAll()
            // §2.1 legacy map for the one tile that carries gender; the rest grey.
            assertEquals(TileColor.BLUE, after.first { it.position == 0 }.color)
            for (pos in 1 until Tunables.totalTiles) {
                assertEquals(TileColor.GREY, after.first { it.position == pos }.color)
            }
            val t5 = after.first { it.position == 5 }
            assertEquals(Tunables.fadeInDefaultMs, t5.fadeInMs)
            assertEquals(Tunables.fadeOutDefaultMs, t5.fadeOutMs)
            assertEquals(Tunables.gainDefaultDbX10, t5.gainDbX10)
            assertNull(t5.audioUri)
            assertNull(t5.photoPath)
        }
    }

    // ---- UX12 §2: the v3 archive round trip and the EQ clamp -------------------

    @Test
    fun v3RoundTripKeepsEq() {
        runBlocking {
            seed()
            val eq = listOf(120, -60, 0, 45, -120, 30, -15)
            tileRepository.upsertAll(
                tileRepository.loadAll().map {
                    if (it.position == 0) it.copy(eqDbX10 = eq) else it
                },
            )
            val file = File(File(ctx.filesDir, "export").apply { mkdirs() }, "ux12-v3.ppad")
            ppadBackup.exportToStream(FileOutputStream(file)) { _, _ -> }
            // The manifest carries the current format_version (v4 since PGN1
            // added grid_pages) and eq_db_x10 per tile.
            java.util.zip.ZipFile(file).use { z ->
                val man = JSONObject(
                    z.getInputStream(z.getEntry("manifest.json")).readBytes()
                        .toString(Charsets.UTF_8),
                )
                assertEquals(Tunables.ppadFormatVersion, man.getInt("format_version"))
                val tiles = man.getJSONArray("tiles")
                var found = false
                for (i in 0 until tiles.length()) {
                    val entry = tiles.getJSONObject(i)
                    if (entry.getInt("position") == 0) {
                        found = true
                        val arr = entry.getJSONArray("eq_db_x10")
                        assertEquals(Tunables.eqBandCount, arr.length())
                        for (b in eq.indices) assertEquals(eq[b], arr.getInt(b))
                    }
                }
                assertTrue("tile 0 missing from the manifest", found)
            }
            ppadBackup.importFromStream(FileInputStream(file))
            val t0 = tileRepository.loadAll().first { it.position == 0 }
            assertEquals("v3 round trip must keep the EQ", eq, t0.eqDbX10)
        }
    }

    @Test
    fun v3EqValuesClampToRange() {
        runBlocking {
            seed()
            val tilesArray = JSONArray()
            for (pos in 0 until Tunables.totalTiles) {
                val o = JSONObject()
                    .put("position", pos)
                    .put("name", "T$pos")
                    .put("photo", JSONObject.NULL)
                    .put("track", JSONObject.NULL)
                if (pos == 0) {
                    // Task §3 clamp; EQ3: the range is ±200 tenths — 500 → 200,
                    // −500 → −200, values inside the range survive as-is.
                    // EQ2: seven values — an array of a different length is
                    // ignored entirely (see the mismatch test below).
                    o.put(
                        "eq_db_x10",
                        JSONArray().put(200).put(-200).put(500).put(0).put(-500)
                            .put(120).put(-120),
                    )
                }
                tilesArray.put(o)
            }
            val doc = JSONObject()
                .put("format", "partypad")
                .put("format_version", 3)
                .put("app_version", "test-ux12")
                .put("created_utc", "")
                .put("settings", JSONObject())
                .put("tiles", tilesArray)
            val file = File(File(ctx.filesDir, "export").apply { mkdirs() }, "ux12-clamp.ppad")
            PpadArchive.build(FileOutputStream(file), doc.toString(), emptyList())

            val rows = ppadBackup.importFromStream(FileInputStream(file))
            assertEquals(Tunables.totalTiles, rows)
            val t0 = tileRepository.loadAll().first { it.position == 0 }
            assertEquals(listOf(200, -200, 200, 0, -200, 120, -120), t0.eqDbX10)
        }
    }

    @Test
    fun fiveBandEqDocumentImportsWithFlatEq() {
        // EQ2 (owner request): a five-band UX12 document's eq_db_x10 array
        // length differs from the current seven — the old settings are
        // ignored and every band imports at the zero default.
        runBlocking {
            seed()
            val tilesArray = JSONArray()
            for (pos in 0 until Tunables.totalTiles) {
                val o = JSONObject()
                    .put("position", pos)
                    .put("name", "T$pos")
                    .put("photo", JSONObject.NULL)
                    .put("track", JSONObject.NULL)
                if (pos == 0) {
                    o.put(
                        "eq_db_x10",
                        JSONArray().put(120).put(-60).put(0).put(45).put(-120),
                    )
                }
                tilesArray.put(o)
            }
            val doc = JSONObject()
                .put("format", "partypad")
                .put("format_version", 3)
                .put("app_version", "test-eq2")
                .put("created_utc", "")
                .put("settings", JSONObject())
                .put("tiles", tilesArray)
            val file = File(File(ctx.filesDir, "export").apply { mkdirs() }, "eq2-mismatch.ppad")
            PpadArchive.build(FileOutputStream(file), doc.toString(), emptyList())

            val rows = ppadBackup.importFromStream(FileInputStream(file))
            assertEquals(Tunables.totalTiles, rows)
            val t0 = tileRepository.loadAll().first { it.position == 0 }
            assertEquals(
                "a mismatched-length eq array must import flat",
                List(Tunables.eqBandCount) { Tunables.eqDefaultDbX10 },
                t0.eqDbX10,
            )
        }
    }

    // ---- PGN1: a genuine 28-row v3 document (the 2026.1.x export shape) --------

    @Test
    fun v3_28RowDocumentImportsIntoFullStore() {
        runBlocking {
            seed()
            // The exact shape the 2026.1.x builds exported: format_version 3,
            // the old 28-row store, color_key + eq_db_x10 per tile, no
            // grid_pages in settings.
            val tilesArray = JSONArray()
            for (pos in 0 until 28) {
                val o = JSONObject()
                    .put("position", pos)
                    .put("name", if (pos < 3) "T$pos" else "")
                    .put(
                        "color_key",
                        when (pos) {
                            0 -> TileColor.PINK.key
                            1 -> TileColor.BLUE.key
                            else -> TileColor.GREY.key
                        },
                    )
                    .put("photo", JSONObject.NULL)
                    .put("track", JSONObject.NULL)
                    .put("fade_in_ms", 300)
                    .put("fade_out_ms", 1500)
                    .put("gain_db_x10", 25)
                if (pos == 0) {
                    // EQ2: seven values — a five-value array would be ignored.
                    o.put(
                        "eq_db_x10",
                        JSONArray().put(30).put(-45).put(0).put(60).put(-15)
                            .put(10).put(-10),
                    )
                }
                tilesArray.put(o)
            }
            val doc = JSONObject()
                .put("format", "partypad")
                .put("format_version", 3)
                .put("app_version", "2026.1.4")
                .put("created_utc", "")
                .put(
                    "settings",
                    JSONObject()
                        .put("grid_long", 6)
                        .put("grid_short", 3)
                        .put("theme_mode", ThemeMode.DARK.tag),
                )
                .put("tiles", tilesArray)
            val file = File(File(ctx.filesDir, "export").apply { mkdirs() }, "pgn1-v3-28.ppad")
            PpadArchive.build(FileOutputStream(file), doc.toString(), emptyList())

            val rows = ppadBackup.importFromStream(FileInputStream(file))
            assertEquals(Tunables.totalTiles, rows)
            val after = tileRepository.loadAll()
            assertEquals(Tunables.totalTiles, after.size)
            // The archive's 28 rows keep their data, clamps included.
            val t0 = after.first { it.position == 0 }
            assertEquals("T0", t0.name)
            assertEquals(TileColor.PINK, t0.color)
            assertEquals(listOf(30, -45, 0, 60, -15, 10, -10), t0.eqDbX10)
            assertEquals(300, t0.fadeInMs)
            assertEquals(TileColor.BLUE, after.first { it.position == 1 }.color)
            assertEquals(TileColor.GREY, after.first { it.position == 27 }.color)
            // The store tail is padded with empty grey tiles.
            for (pos in 28 until Tunables.totalTiles) {
                val t = after.first { it.position == pos }
                assertEquals("tile $pos", TileColor.GREY, t.color)
                assertEquals("", t.name)
                assertNull(t.audioUri)
            }
            // Settings travel with the archive; the page count is the store
            // default — a v3 document has no grid_pages.
            assertEquals(6, settings.gridLong.first())
            assertEquals(3, settings.gridShort.first())
            assertEquals(ThemeMode.DARK.tag, settings.themeMode.first())
            assertEquals(Tunables.gridPagesDefault, settings.gridPages.first())
            // PGN2: a v3 document carries no page_names — every slot empty.
            assertEquals(List(Tunables.gridPagesMax) { "" }, settings.pageNames.first())
        }
    }

    // ---- PGN2: page names travel with the archive -------------------------------

    @Test
    fun pageNamesTravelWithTheArchive() {
        runBlocking {
            seed()
            settings.setPageName(0, "Вечер")
            settings.setPageName(4, "Финал")
            val file = File(File(ctx.filesDir, "export").apply { mkdirs() }, "pgn2-names.ppad")
            ppadBackup.exportToStream(FileOutputStream(file)) { _, _ -> }
            // The manifest carries the five slots, unnamed ones as "".
            java.util.zip.ZipFile(file).use { z ->
                val man = JSONObject(
                    z.getInputStream(z.getEntry("manifest.json")).readBytes()
                        .toString(Charsets.UTF_8),
                )
                val arr = man.getJSONObject("settings").getJSONArray("page_names")
                assertEquals(Tunables.gridPagesMax, arr.length())
                assertEquals("Вечер", arr.getString(0))
                assertEquals("", arr.getString(1))
                assertEquals("Финал", arr.getString(4))
            }
            // Wipe the local names, import the archive back.
            settings.setPageName(0, "")
            settings.setPageName(4, "")
            assertEquals(List(Tunables.gridPagesMax) { "" }, settings.pageNames.first())
            ppadBackup.importFromStream(FileInputStream(file))
            assertEquals(listOf("Вечер", "", "", "", "Финал"), settings.pageNames.first())
        }
    }

    // ---- helpers ----------------------------------------------------------------

    /** On-device export of an old commit (PB5 supplement); null when absent. */
    private fun onDeviceFile(name: String): File? {
        val candidates = listOf(
            File("../evidence/UX10/fixtures/on-device/$name"),
            File("evidence/UX10/fixtures/on-device/$name"),
        )
        return candidates.firstOrNull { it.isFile }
    }

    private fun assetFile(name: String): File {
        val f = File(File(ctx.filesDir, "audio-src").apply { mkdirs() }, name)
        f.writeBytes(assetBytes(name))
        return f
    }

    /** Seed → import → (tile rows, media digests); ids/timestamps excluded. */
    private suspend fun importSnapshot(file: File): Pair<String, String> {
        seed()
        ppadBackup.importFromStream(FileInputStream(file))
        val rows = tileRepository.loadAll().sortedBy { it.position }
            .joinToString("|") { t: Tile ->
                listOf(
                    t.position, t.name, t.color, t.photoPath, t.audioDisplayName,
                    t.audioDurationMs, t.startMs, t.endMs, t.photoTransform.scale,
                    t.photoTransform.offsetX, t.photoTransform.offsetY,
                    t.fadeInMs, t.fadeOutMs, t.gainDbX10,
                    t.audioUri?.substringAfterLast('/'),
                ).joinToString(",")
            }
        val media = listOf("photos", "tracks").joinToString("#") { dir ->
            File(ctx.filesDir, dir).walkTopDown().filter { it.isFile }.sortedBy { it.path }
                .joinToString(",") { f -> "${f.name}:${sha256(f)}" }
        }
        return rows to media
    }

    /** manifest.json as canonical JSON, minus the export timestamp. */
    private fun manifestJson(file: File): String =
        java.util.zip.ZipFile(file).use { z ->
            JSONObject(
                z.getInputStream(z.getEntry("manifest.json")).readBytes()
                    .toString(Charsets.UTF_8),
            ).put("created_utc", "").toString()
        }

    private suspend fun assertRejected(file: File, kind: PpadErrorKind, before: String) {
        val outcome = runCatching {
            ppadBackup.importFromStream(FileInputStream(file))
        }
        assertTrue("import must reject " + file.name, outcome.isFailure)
        val e = outcome.exceptionOrNull()
        assertTrue("must throw PpadException, got: $e", e is PpadException)
        assertEquals("wrong kind for " + file.name, kind, (e as PpadException).kind)
        assertEquals("state changed during rejected import of " + file.name,
            before, digest())
    }

    private fun assetStream(name: String) =
        ctx.assets.open(if (name.startsWith("fixtures/")) name else "fixtures/$name")

    private fun assetBytes(name: String): ByteArray =
        assetStream(name).use { it.readBytes() }

    private fun copyFixture(name: String): File {
        val f = File(File(ctx.filesDir, "audio-src").apply { mkdirs() }, name)
        ctx.assets.open("fixtures/$name").use { input ->
            f.outputStream().use { output -> input.copyTo(output) }
        }
        return f
    }

    private fun writePhoto(name: String, seed: Int): File {
        val f = File(File(ctx.filesDir, "photos").apply { mkdirs() }, name)
        val bytes = ByteArray(4096)
        java.util.Random(seed.toLong()).nextBytes(bytes)
        bytes[0] = 0xFF.toByte()
        bytes[1] = 0xD8.toByte()
        f.writeBytes(bytes)
        return f
    }

    /** Row + media-file digest: the «current data unchanged» snapshot. */
    private fun digest(): String = runBlocking {
        val rows = tileRepository.loadAll().sortedBy { it.position }
            .joinToString("|") { t: Tile ->
                listOf(
                    t.id, t.position, t.name, t.color, t.photoPath, t.audioUri,
                    t.audioDisplayName, t.audioDurationMs, t.startMs, t.endMs,
                    t.photoTransform.scale, t.photoTransform.offsetX, t.photoTransform.offsetY,
                    t.fadeInMs, t.fadeOutMs, t.gainDbX10, t.updatedAt,
                ).joinToString(",")
            }
        val files = listOf("photos", "tracks", "audio-src").joinToString("#") { dir ->
            File(ctx.filesDir, dir).walkTopDown().filter { it.isFile }.sortedBy { it.path }
                .joinToString(",") { f -> "${f.path}:${f.length()}:${sha256(f)}" }
        }
        sha256String("$rows#$files")
    }

    private fun sha256(f: File): String = sha256Bytes(f.readBytes())

    private fun sha256Bytes(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun sha256String(s: String): String = sha256Bytes(s.toByteArray())
}