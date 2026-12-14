package io.github.alexolvin.partypad

import android.content.Context
import android.net.Uri
import androidx.room.withTransaction
import androidx.test.core.app.ApplicationProvider
import io.github.alexolvin.partypad.backup.PpadArchive
import io.github.alexolvin.partypad.backup.PpadErrorKind
import io.github.alexolvin.partypad.backup.PpadException
import io.github.alexolvin.partypad.backup.PpadManifest
import io.github.alexolvin.partypad.backup.PpadTileEntry
import io.github.alexolvin.partypad.backup.PpadTrackEntry
import io.github.alexolvin.partypad.backup.toJsonObject
import io.github.alexolvin.partypad.config.ThemeMode
import io.github.alexolvin.partypad.config.Tunables
import io.github.alexolvin.partypad.domain.PhotoTransform
import io.github.alexolvin.partypad.domain.Tile
import io.github.alexolvin.partypad.domain.TileColor
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.Collections
import java.util.Random
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * UX3 §2.4 T-PP-1/2/3 — the `.ppad` backup round-trip and the import
 * defences, as instrumented tests over the real [io.github.alexolvin.partypad.backup.PpadBackup]
 * (in-memory Room DB, real filesDir).
 *
 * T-PP-1: six non-default tiles (photos, tracks in four formats, non-default
 * A/D/gain, pan/zoom) → export → clear → import; the tile rows must come back
 * equal (id/uri/path/updated_at excluded) and every track/photo file must
 * match its source SHA-256. T-PP-2: zip-slip, a future `format_version` (one
 * past [io.github.alexolvin.partypad.config.Tunables.ppadMaxFormatVersion]), a
 * missing track file and a corrupted ZIP are each
 * rejected with their typed kind and leave the DB + files byte-identical. T-PP-3: a tile whose track file died
 * before the export is exported WITHOUT its track («без трека: 1») and the
 * archive still imports.
 *
 * Tracks use `file://` sources (the branch imported tracks take as well);
 * the content://-MIME branch is exercised by the S14 owner scenario on a
 * real device. The stream APIs ([PpadBackup.exportToStream] /
 * [PpadBackup.importFromStream]) are the same orchestration the URI wrappers
 * delegate to.
 */
class PpadBackupTest {

    private val app: TestApp = ApplicationProvider.getApplicationContext()
    private val ctx: Context = app
    private val container get() = app.container

    @Before
    fun cleanState() {
        listOf("photos", "tracks", "audio-src", "export", "bad").forEach {
            File(ctx.filesDir, it).deleteRecursively()
        }
        File(ctx.cacheDir, "ppad-extract").deleteRecursively()
        ctx.cacheDir.listFiles { f -> f.name.startsWith("ppad-stage") }?.forEach { it.delete() }
    }

    // ---- T-PP-1: the round-trip ------------------------------------------------

    @Test
    fun tpp1RoundTrip() = runBlocking {
        val c = container
        P2Setup.populate()

        // Media sources: four track formats + three deterministic photos.
        val srcMp3 = copyFixture("metro_cbr.mp3")
        val srcM4a = copyFixture("metro.m4a")
        val srcOgg = copyFixture("metro.ogg")
        val srcFlac = copyFixture("metro_44k16.flac")
        val photoA = writePhoto("src-a.jpg", 11)
        val photoB = writePhoto("src-b.jpg", 22)
        val photoC = writePhoto("src-c.jpg", 33)

        // Six non-default tiles (positions 0..5), one per TileColor so the
        // round-trip covers every `color_key`; the rest stay as seeded.
        val originals = listOf(
            Tile(
                position = 0, name = "Аня", color = TileColor.BLUE,
                photoPath = "photos/src-a.jpg",
                audioUri = Uri.fromFile(srcMp3).toString(),
                audioDisplayName = "metro_cbr.mp3", audioDurationMs = 2000,
                startMs = 500, endMs = 1500,
                photoTransform = PhotoTransform(2.0f, 0.1f, -0.05f),
                fadeInMs = 300, fadeOutMs = 1500, gainDbX10 = 25,
            ),
            Tile(
                position = 1, name = "Борис", color = TileColor.PINK,
                photoPath = "photos/src-b.jpg",
                audioUri = Uri.fromFile(srcM4a).toString(),
                audioDisplayName = "metro.m4a", audioDurationMs = 3000,
                photoTransform = PhotoTransform(1.0f, 0f, 0f),
                // -50 = gainMinDbX10, the legal domain edge: the import
                // clamps anything beyond it (tppImportClampsOutOfRange).
                fadeInMs = 0, fadeOutMs = 5000, gainDbX10 = -50,
                eqDbX10 = listOf(12, -6, 0, 3, -12),
            ),
            Tile(
                position = 2, name = "Вера", color = TileColor.ORANGE,
                audioUri = Uri.fromFile(srcOgg).toString(),
                audioDisplayName = "metro.ogg", audioDurationMs = 1000,
                fadeInMs = 1000, fadeOutMs = 0, gainDbX10 = 60,
            ),
            Tile(
                position = 3, name = "Гоша", color = TileColor.BLUE,
                photoPath = "photos/src-c.jpg",
                photoTransform = PhotoTransform(1.5f, 0f, 0f),
                fadeInMs = 0, fadeOutMs = 2000, gainDbX10 = 0,
            ),
            Tile(
                position = 4, name = "Дана", color = TileColor.ORANGE,
                photoPath = "photos/src-a.jpg",
                audioUri = Uri.fromFile(srcFlac).toString(),
                audioDisplayName = "metro_44k16.flac", audioDurationMs = 4000,
                startMs = 0, endMs = 4000,
                photoTransform = PhotoTransform(3.0f, 0.2f, 0.2f),
                fadeInMs = 500, fadeOutMs = 2500, gainDbX10 = -30,
            ),
            Tile(position = 5, name = "Егор", color = TileColor.GREY),
        )
        val seeded = c.tileRepository.loadAll()
        c.tileRepository.upsertAll(
            seeded.map { t -> originals.firstOrNull { it.position == t.position } ?: t },
        )

        // Non-default exportable settings (grid, theme).
        c.settings.setGridLong(6)
        c.settings.setGridShort(3)
        c.settings.setThemeMode(ThemeMode.DARK.tag)

        val ppad = File(File(ctx.filesDir, "export").apply { mkdirs() }, "roundtrip.ppad")
        val progress = mutableListOf<Pair<Int, Int>>()
        val outcome = c.ppadBackup.exportToStream(FileOutputStream(ppad)) { done, total ->
            progress += done to total
        }
        assertEquals(Tunables.totalTiles, outcome.exportedTiles)
        assertEquals(0, outcome.missingTracks)
        assertEquals(Tunables.totalTiles, progress.size)
        assertEquals(Tunables.totalTiles to Tunables.totalTiles, progress.last())

        // §2.2 layout: the manifest DEFLATED, the media STORED.
        ZipFile(ppad).use { zip ->
            assertEquals(ZipEntry.DEFLATED, zip.getEntry("manifest.json")!!.method)
            val entries = Collections.list(zip.entries())
            val names = entries.map { it.name }
            assertTrue(
                "archive is missing media entries: $names",
                names.containsAll(
                    listOf(
                        "photos/0.jpg", "photos/1.jpg", "photos/3.jpg", "photos/4.jpg",
                        "tracks/0.mp3", "tracks/1.m4a", "tracks/2.ogg", "tracks/4.flac",
                    ),
                ),
            )
            entries.filter { it.name != "manifest.json" }.forEach {
                assertEquals("media entry must be STORED: " + it.name, ZipEntry.STORED, it.method)
            }
        }

        // Source hashes, taken before the clear step deletes the sources.
        val trackHashes = mapOf(
            "tracks/0.mp3" to sha256(srcMp3),
            "tracks/1.m4a" to sha256(srcM4a),
            "tracks/2.ogg" to sha256(srcOgg),
            "tracks/4.flac" to sha256(srcFlac),
        )
        val photoHashes = mapOf(
            "photos/0.jpg" to sha256(photoA),
            "photos/1.jpg" to sha256(photoB),
            "photos/3.jpg" to sha256(photoC),
            "photos/4.jpg" to sha256(photoA),
        )
        val expectedSigs = originals.map { it.sig() }.sortedBy { it.position }

        // Clear: every row + every media file gone.
        c.database.withTransaction { c.database.tiles().deleteAll() }
        File(ctx.filesDir, "photos").deleteRecursively()
        File(ctx.filesDir, "tracks").deleteRecursively()
        File(ctx.filesDir, "audio-src").deleteRecursively()

        val rows = c.ppadBackup.importFromStream(FileInputStream(ppad))
        assertEquals(Tunables.totalTiles, rows)

        val after = c.tileRepository.loadAll()
        assertEquals(Tunables.totalTiles, after.size)
        // The rows are equal except id / audioUri / photoPath / updatedAt.
        assertEquals(
            expectedSigs,
            after.filter { it.position <= 5 }.map { it.sig() }.sortedBy { it.position },
        )
        trackHashes.forEach { (name, hash) ->
            val f = File(ctx.filesDir, name)
            assertTrue("imported track missing: $name", f.isFile)
            assertEquals("imported track hash differs: $name", hash, sha256(f))
        }
        photoHashes.forEach { (name, hash) ->
            val f = File(ctx.filesDir, name)
            assertTrue("imported photo missing: $name", f.isFile)
            assertEquals("imported photo hash differs: $name", hash, sha256(f))
        }
        // Imported tracks play from filesDir/tracks (no SAF grants).
        val tile0 = after.first { it.position == 0 }
        assertTrue(tile0.audioUri!!.startsWith("file:"))
        assertTrue(tile0.audioUri!!.endsWith("tracks/0.mp3"))
        val tile5 = after.first { it.position == 5 }
        assertNull(tile5.audioUri)
        assertNull(tile5.photoPath)
        // Settings travelled (UX3 §2.2).
        assertEquals(6, c.settings.gridLong.first())
        assertEquals(3, c.settings.gridShort.first())
        assertEquals(ThemeMode.DARK.tag, c.settings.themeMode.first())
    }

    // ---- T-PP-2: the import defences ------------------------------------------

    @Test
    fun tpp2Rejections() = runBlocking {
        val c = container
        P2Setup.populate()
        // Pre-populate state so «unchanged» is a meaningful assertion: a row
        // with a track + photo and the files behind them.
        val src = copyFixture("metro_cbr.mp3")
        writePhoto("keep.jpg", 77)
        c.tileRepository.upsertAll(
            c.tileRepository.loadAll().map {
                if (it.position == 0) {
                    it.copy(
                        audioUri = Uri.fromFile(src).toString(),
                        photoPath = "photos/keep.jpg",
                        fadeInMs = 123,
                    )
                } else {
                    it
                }
            },
        )
        val before = digest()
        val badDir = File(ctx.filesDir, "bad").apply { mkdirs() }

        // 1. zip-slip: a legal manifest plus an entry escaping the archive.
        val slip = File(badDir, "slip.ppad")
        ZipOutputStream(FileOutputStream(slip)).use { z ->
            z.putNextEntry(ZipEntry("manifest.json"))
            z.write(minimalManifestJson().toByteArray())
            z.closeEntry()
            z.putNextEntry(ZipEntry("../evil.txt"))
            z.write("evil".toByteArray())
            z.closeEntry()
        }
        assertRejected(slip, PpadErrorKind.INVALID_ARCHIVE, before)

        // 2. A manifest from a newer format_version (one past the current
        // Tunables.ppadMaxFormatVersion is «from the future»).
        val newer = File(badDir, "newer.ppad")
        PpadArchive.build(
            FileOutputStream(newer),
            """{"format":"partypad","format_version":${Tunables.ppadMaxFormatVersion + 1},"tiles":[]}""",
            emptyList(),
        )
        assertRejected(newer, PpadErrorKind.NEWER_VERSION, before)

        // 3. A manifest referencing a track file the archive does not carry.
        val missing = File(badDir, "missing.ppad")
        val manifest = PpadManifest(
            format = "partypad",
            formatVersion = 1,
            appVersion = "test",
            createdUtc = "",
            gridLong = null,
            gridShort = null,
            themeMode = null,
            tiles = (0 until Tunables.totalTiles).map { pos ->
                PpadTileEntry(
                    position = pos,
                    name = "T$pos",
                    colorKey = "grey",
                    audioDisplayName = if (pos == 5) "metro" else null,
                    audioDurationMs = if (pos == 5) 2000L else null,
                    startMs = null,
                    endMs = null,
                    photoScale = 1f,
                    photoOffsetX = 0f,
                    photoOffsetY = 0f,
                    fadeInMs = 0,
                    fadeOutMs = 2000,
                    gainDbX10 = 0,
                    photo = null,
                    track = if (pos == 5) PpadTrackEntry("tracks/5.mp3", "metro", 2000L) else null,
                )
            },
        )
        PpadArchive.build(FileOutputStream(missing), manifest.toJsonObject().toString(), emptyList())
        assertRejected(missing, PpadErrorKind.INVALID_ARCHIVE, before)

        // 4. A corrupted ZIP (garbage bytes, no central directory).
        val corrupt = File(badDir, "corrupt.ppad")
        corrupt.writeText("this is not a zip archive".repeat(64))
        assertRejected(corrupt, PpadErrorKind.INVALID_ARCHIVE, before)

        // Nothing moved: rows and files are byte-identical to the snapshot.
        assertEquals(before, digest())
    }

    // ---- T-PP-3: the dead-track export -----------------------------------------

    @Test
    fun tpp3MissingTrackExport() = runBlocking {
        val c = container
        P2Setup.populate()
        val src = copyFixture("metro.wav")
        c.tileRepository.upsertAll(
            c.tileRepository.loadAll().map {
                if (it.position == 7) {
                    it.copy(
                        audioUri = Uri.fromFile(src).toString(),
                        audioDisplayName = "metro.wav",
                        audioDurationMs = 1000,
                        fadeInMs = 200,
                    )
                } else {
                    it
                }
            },
        )
        // The source dies before the export (file removed — §2.2).
        assertTrue(src.delete())

        val ppad = File(File(ctx.filesDir, "export").apply { mkdirs() }, "missing-src.ppad")
        val outcome = c.ppadBackup.exportToStream(FileOutputStream(ppad)) { _, _ -> }
        assertEquals(Tunables.totalTiles, outcome.exportedTiles)
        // The «без трека: 1» message is formatted from this count.
        assertEquals(1, outcome.missingTracks)

        // The archive still imports: tile 7 keeps its metadata, no track file.
        c.database.withTransaction { c.database.tiles().deleteAll() }
        val rows = c.ppadBackup.importFromStream(FileInputStream(ppad))
        assertEquals(Tunables.totalTiles, rows)
        val tile7 = c.tileRepository.loadAll().first { it.position == 7 }
        assertNull(tile7.audioUri)
        assertEquals("metro.wav", tile7.audioDisplayName)
        assertEquals(1000L, tile7.audioDurationMs!!)
        assertEquals(200, tile7.fadeInMs)
        val trackFiles = File(ctx.filesDir, "tracks").listFiles()?.filter { it.isFile } ?: emptyList()
        assertTrue("no track files expected", trackFiles.isEmpty())
    }

    // ---- UX4 §2.1: the `.ppad` v1 (gender) import --------------------------------

    @Test
    fun tppV1LegacyImport() = runBlocking {
        val c = container
        P2Setup.populate()
        // A distinct pre-state so the import overwrite is observable.
        c.tileRepository.upsertAll(
            c.tileRepository.loadAll().map { it.copy(name = "old", color = TileColor.ORANGE) },
        )
        val v1 = File(File(ctx.filesDir, "export").apply { mkdirs() }, "legacy-v1.ppad")
        PpadArchive.build(FileOutputStream(v1), legacyV1ManifestJson(), emptyList())

        val rows = c.ppadBackup.importFromStream(FileInputStream(v1))
        assertEquals(Tunables.totalTiles, rows)

        val after = c.tileRepository.loadAll()
        // §2.1 legacy map: MALE→blue, FEMALE→pink, NONE→grey.
        assertEquals(TileColor.BLUE, after.first { it.position == 0 }.color)
        assertEquals(TileColor.PINK, after.first { it.position == 1 }.color)
        for (pos in 2 until Tunables.totalTiles) {
            assertEquals(
                "position $pos must import as grey",
                TileColor.GREY,
                after.first { it.position == pos }.color,
            )
        }
        // The rest of the v1 row travelled too.
        assertEquals("Tile0", after.first { it.position == 0 }.name)
        assertEquals(2000, after.first { it.position == 0 }.fadeOutMs)
        assertNull(after.first { it.position == 0 }.audioUri)
    }

    // ---- UX10 §2.1: the import clamps out-of-domain values --------------------

    @Test
    fun tppImportClampsOutOfRange() = runBlocking {
        val c = container
        P2Setup.populate()
        val file = File(File(ctx.filesDir, "export").apply { mkdirs() }, "clamp.ppad")
        val manifest = PpadManifest(
            format = "partypad",
            formatVersion = Tunables.ppadFormatVersion,
            appVersion = "test",
            createdUtc = "",
            gridLong = null,
            gridShort = null,
            themeMode = null,
            tiles = (0 until Tunables.totalTiles).map { pos ->
                PpadTileEntry(
                    position = pos,
                    name = "T$pos",
                    colorKey = "grey",
                    audioDisplayName = null,
                    audioDurationMs = null,
                    startMs = null,
                    endMs = null,
                    photoScale = 1f,
                    photoOffsetX = 0f,
                    photoOffsetY = 0f,
                    fadeInMs = 0,
                    fadeOutMs = 2000,
                    gainDbX10 = if (pos == 0) -60 else 0,
                    eqDbX10 = if (pos == 0) listOf(200, -200, 0, 0, 0)
                              else List(Tunables.eqBandCount) { Tunables.eqDefaultDbX10 },
                    photo = null,
                    track = null,
                )
            },
        )
        PpadArchive.build(FileOutputStream(file), manifest.toJsonObject().toString(), emptyList())
        val rows = c.ppadBackup.importFromStream(FileInputStream(file))
        assertEquals(Tunables.totalTiles, rows)
        val t0 = c.tileRepository.loadAll().first { it.position == 0 }
        assertEquals(Tunables.gainMinDbX10, t0.gainDbX10)
        assertEquals(Tunables.eqMaxDbX10, t0.eqDbX10[0])
        assertEquals(Tunables.eqMinDbX10, t0.eqDbX10[1])
    }

    // ---- EQ1: the format-version peek behind the «no equalizer» note ----------

    @Test
    fun tppPeekFormatVersion() = runBlocking {
        val c = container
        P2Setup.populate()
        val exportDir = File(ctx.filesDir, "export").apply { mkdirs() }

        // The current build writes the current format — no note for it.
        val current = File(exportDir, "peek-current.ppad")
        c.ppadBackup.exportToStream(FileOutputStream(current)) { _, _ -> }
        assertEquals(
            Tunables.ppadFormatVersion,
            c.ppadBackup.peekFormatVersion(Uri.fromFile(current)),
        )

        // The owner's 2026-12-13 document shape: v2, no eq_db_x10 anywhere —
        // the Settings import annotates exactly this case.
        val v2 = File(exportDir, "peek-v2.ppad")
        PpadArchive.build(
            FileOutputStream(v2),
            JSONObject()
                .put("format", "partypad")
                .put("format_version", 2)
                .put("tiles", JSONArray())
                .toString(),
            emptyList(),
        )
        assertEquals(2, c.ppadBackup.peekFormatVersion(Uri.fromFile(v2)))

        // A v1 document imports through the legacy map — the peek must agree.
        val v1 = File(exportDir, "peek-v1.ppad")
        PpadArchive.build(FileOutputStream(v1), legacyV1ManifestJson(), emptyList())
        assertEquals(1, c.ppadBackup.peekFormatVersion(Uri.fromFile(v1)))

        // Garbage: the note is a hint — a failed peek is null, never a throw.
        val corrupt = File(exportDir, "peek-corrupt.ppad")
        corrupt.writeText("not a zip".repeat(64))
        assertNull(c.ppadBackup.peekFormatVersion(Uri.fromFile(corrupt)))
    }

    /**
     * A `.ppad` v1 manifest (UX4 §2.1): `format_version` 1, every tile carries
     * the legacy `gender` field instead of `color_key`. Tile 0 = MALE, tile 1 =
     * FEMALE, the rest NONE — the §2.1 import map must turn them into
     * blue / pink / grey (the same map as the Room v5→v6 migration).
     */
    private fun legacyV1ManifestJson(): String {
        val tilesArray = JSONArray()
        for (pos in 0 until Tunables.totalTiles) {
            val gender = when (pos) {
                0 -> "MALE"
                1 -> "FEMALE"
                else -> "NONE"
            }
            tilesArray.put(
                JSONObject()
                    .put("position", pos)
                    .put("name", "Tile$pos")
                    .put("gender", gender)
                    .put("audio_display_name", JSONObject.NULL)
                    .put("audio_duration_ms", JSONObject.NULL)
                    .put("start_ms", JSONObject.NULL)
                    .put("end_ms", JSONObject.NULL)
                    .put("photo_scale", 1.0)
                    .put("photo_offset_x", 0.0)
                    .put("photo_offset_y", 0.0)
                    .put("fade_in_ms", 0)
                    .put("fade_out_ms", 2000)
                    .put("gain_db_x10", 0)
                    .put("photo", JSONObject.NULL)
                    .put("track", JSONObject.NULL),
            )
        }
        return JSONObject()
            .put("format", "partypad")
            .put("format_version", 1)
            .put("app_version", "test-v1")
            .put("created_utc", "")
            .put("settings", JSONObject().put("grid_long", 5).put("grid_short", 2))
            .put("tiles", tilesArray)
            .toString()
    }

    // ---- helpers ----------------------------------------------------------------

    /** The row signature T-PP-1 compares: everything except id/uri/path/updated_at. */
    private data class RowSig(
        val position: Int,
        val name: String,
        val color: TileColor,
        val audioDisplayName: String?,
        val audioDurationMs: Long?,
        val startMs: Long?,
        val endMs: Long?,
        val scale: Float,
        val offsetX: Float,
        val offsetY: Float,
        val fadeInMs: Int,
        val fadeOutMs: Int,
        val gainDbX10: Int,
        val eqDbX10: List<Int>,
    )

    private fun Tile.sig() = RowSig(
        position = position,
        name = name,
        color = color,
        audioDisplayName = audioDisplayName,
        audioDurationMs = audioDurationMs,
        startMs = startMs,
        endMs = endMs,
        scale = photoTransform.scale,
        offsetX = photoTransform.offsetX,
        offsetY = photoTransform.offsetY,
        fadeInMs = fadeInMs,
        fadeOutMs = fadeOutMs,
        gainDbX10 = gainDbX10,
        eqDbX10 = eqDbX10,
    )

    /** The T-PP-2 state digest: every row field + every media file (name, size, hash). */
    private fun digest(): String = runBlocking {
        val rows = container.tileRepository.loadAll().sortedBy { it.position }
            .joinToString("|") { t ->
                listOf(
                    t.id, t.position, t.name, t.color, t.photoPath, t.audioUri,
                    t.audioDisplayName, t.audioDurationMs, t.startMs, t.endMs,
                    t.photoTransform.scale, t.photoTransform.offsetX, t.photoTransform.offsetY,
                    t.fadeInMs, t.fadeOutMs, t.gainDbX10, t.eqDbX10, t.updatedAt,
                ).joinToString(",")
            }
        val files = listOf("photos", "tracks", "audio-src").joinToString("#") { dir ->
            File(ctx.filesDir, dir).walkTopDown().filter { it.isFile }.sortedBy { it.path }
                .joinToString(",") { f -> "${f.path}:${f.length()}:${sha256(f)}" }
        }
        sha256String("$rows#$files")
    }

    private suspend fun assertRejected(file: File, kind: PpadErrorKind, digestBefore: String) {
        val outcome = runCatching { container.ppadBackup.importFromStream(FileInputStream(file)) }
        assertTrue("import must reject " + file.name, outcome.isFailure)
        val e = outcome.exceptionOrNull()
        assertTrue("must throw PpadException, got: $e", e is PpadException)
        assertEquals("wrong rejection kind for " + file.name, kind, (e as PpadException).kind)
        assertEquals("state changed during rejected import of " + file.name, digestBefore, digest())
    }

    private fun minimalManifestJson() = PpadManifest(
        format = "partypad",
        formatVersion = 1,
        appVersion = "test",
        createdUtc = "",
        gridLong = null,
        gridShort = null,
        themeMode = null,
        tiles = emptyList(),
    ).toJsonObject().toString()

    /** Copies an audio fixture into filesDir/audio-src and returns the file. */
    private fun copyFixture(name: String): File {
        val f = File(File(ctx.filesDir, "audio-src").apply { mkdirs() }, name)
        ctx.assets.open("fixtures/$name").use { input ->
            f.outputStream().use { output -> input.copyTo(output) }
        }
        return f
    }

    /**
     * Writes a deterministic pseudo-JPEG into filesDir/photos. The backup
     * treats photo bytes as opaque (copy + hash), so the payload only has to
     * be stable and realistic-looking at the magic-number level.
     */
    private fun writePhoto(name: String, seed: Int): File {
        val f = File(File(ctx.filesDir, "photos").apply { mkdirs() }, name)
        val bytes = ByteArray(4096)
        Random(seed.toLong()).nextBytes(bytes)
        bytes[0] = 0xFF.toByte()
        bytes[1] = 0xD8.toByte()
        f.writeBytes(bytes)
        return f
    }

    private fun sha256(f: File): String = sha256Bytes(f.readBytes())

    private fun sha256Bytes(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun sha256String(s: String): String = sha256Bytes(s.toByteArray())
}