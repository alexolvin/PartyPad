package io.github.alexolvin.partypad.backup

import io.github.alexolvin.partypad.config.Tunables
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/**
 * The `.ppad` archive mechanics (UX3 §2): build, stage, validate and extract.
 * Pure `java.util.zip` + `java.io` — no Android types, so the rules are
 * identical on device and in instrumented tests.
 *
 * Layout: `manifest.json` DEFLATED; the media under `photos/`, `tracks/` and
 * `backgrounds/` (BG2 §1 — the active disk background picture) is STORED (the
 * media is already compressed — re-deflating only burns CPU).
 * (Kotlin block comments nest: a slash-asterisk pair written inside this
 * KDoc would open a comment that never closes.)
 */
object PpadArchive {

    /** The archive format tag of [PpadManifest]. */
    const val FORMAT_TAG = "partypad"

    /** The archive-relative media directories of the manifest contract (§2.2). */
    const val PHOTOS_PREFIX = "photos/"
    const val TRACKS_PREFIX = "tracks/"

    /** BG2 §1: the archive-relative directory of the disk background picture. */
    const val BACKGROUNDS_PREFIX = "backgrounds/"

    /** One media entry to write: zip name, the measured (size, crc-32) and a
     *  fresh stream factory — [build] reads it once for the STORED payload. */
    data class MediaEntry(
        val zipName: String,
        val size: Long,
        val crc: Long,
        val open: () -> InputStream,
    )

    /**
     * Writes a complete archive to [out]. [media] entries are copied through
     * as-is (STORED); `java.util.zip` requires the size, compressed size and
     * crc-32 of a STORED entry to be set before the payload is written, so the
     * caller measures them first with [measure] over the same source.
     */
    fun build(out: OutputStream, manifestJson: String, media: List<MediaEntry>) {
        ZipOutputStream(out).use { zip ->
            val manifestBytes = manifestJson.toByteArray(Charsets.UTF_8)
            val manifestEntry = ZipEntry(MANIFEST_NAME)
            manifestEntry.method = ZipEntry.DEFLATED
            zip.putNextEntry(manifestEntry)
            zip.write(manifestBytes)
            zip.closeEntry()
            media.forEach { item ->
                val entry = ZipEntry(item.zipName)
                entry.method = ZipEntry.STORED
                entry.size = item.size
                entry.compressedSize = item.size
                entry.crc = item.crc
                zip.putNextEntry(entry)
                var written = 0L
                item.open().use { input ->
                    val buffer = ByteArray(BUF_SIZE)
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        zip.write(buffer, 0, read)
                        written += read
                    }
                }
                if (written != item.size) {
                    // The source changed between the measure pass and this one;
                    // a STORED entry with a lying size would corrupt the archive.
                    throw PpadException(PpadErrorKind.IO_FAILED)
                }
                zip.closeEntry()
            }
        }
    }

    /**
     * Single pass over [source] returning (byte count, crc-32) — the STORED
     * metadata [build] needs up front. The export write pass re-opens the same
     * source through [MediaEntry.open].
     */
    fun measure(source: InputStream): Pair<Long, Long> {
        var size = 0L
        val crc = CRC32()
        source.use { input ->
            val buffer = ByteArray(BUF_SIZE)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                size += read
                crc.update(buffer, 0, read)
            }
        }
        return size to crc.value
    }

    /**
     * Streams the selected document into [stage] (a fresh file under the app
     * cache), enforcing [Tunables.ppadMaxUncompressedBytes] on the archive
     * file itself while copying. Returns the copied byte count.
     */
    fun stageToTempFile(source: InputStream, stage: File, capBytes: Long): Long {
        var total = 0L
        source.use { input ->
            stage.outputStream().use { output ->
                val buffer = ByteArray(BUF_SIZE)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    total += read
                    if (total > capBytes) {
                        throw PpadException(PpadErrorKind.TOO_LARGE)
                    }
                    output.write(buffer, 0, read)
                }
            }
        }
        return total
    }

    /**
     * Validates [zipFile] against UX3 §2.3 and extracts it into [extractDir]:
     *
     * 1. every entry name is `manifest.json`, `photos/…`, `tracks/…` or
     *    `backgrounds/…` — no `..` segment, no absolute path (zip-slip);
     * 2. the summed UNCOMPRESSED size stays inside the cap (and is re-checked
     *    while extracting, so a lying central directory cannot slip through);
     * 3. `manifest.json` parses, `format == "partypad"`,
     *    `1 <= format_version <= [Tunables.ppadMaxFormatVersion]`;
     * 4. every file the manifest references is present in the archive;
     * 5. the tile list is structurally sound: at most [Tunables.totalTiles]
     *    entries, unique positions inside the store range (the store
     *    invariant, 3.1; PGN1 — older documents carry fewer rows and are
     *    padded empty on import).
     *
     * Throws [PpadException] with the matching kind on the first violation;
     * [extractDir] is left for the caller to delete.
     */
    fun validateAndExtract(zipFile: File, extractDir: File, capBytes: Long): PpadManifest {
        val zip = try {
            ZipFile(zipFile)
        } catch (t: Throwable) {
            throw PpadException(PpadErrorKind.INVALID_ARCHIVE, t)
        }
        zip.use { zf ->
            val entries = zf.entries().toList()
            entries.forEach { entry ->
                if (!isLegalEntryName(entry.name)) {
                    throw PpadException(PpadErrorKind.INVALID_ARCHIVE)
                }
            }
            val declared = entries.sumOf { it.size.coerceAtLeast(0) }
            if (declared > capBytes) {
                throw PpadException(PpadErrorKind.TOO_LARGE)
            }
            val manifestEntry = zf.getEntry(MANIFEST_NAME)
                ?: throw PpadException(PpadErrorKind.INVALID_ARCHIVE)
            val manifest = runCatching {
                zf.getInputStream(manifestEntry).use {
                    org.json.JSONObject(String(it.readBytes(), Charsets.UTF_8)).toManifest()
                }
            }.getOrElse {
                if (it is PpadException) throw it
                throw PpadException(PpadErrorKind.INVALID_ARCHIVE, it)
            }
            if (manifest.format != FORMAT_TAG) {
                throw PpadException(PpadErrorKind.INVALID_ARCHIVE)
            }
            if (manifest.formatVersion > Tunables.ppadMaxFormatVersion) {
                throw PpadException(PpadErrorKind.NEWER_VERSION)
            }
            if (manifest.formatVersion < FORMAT_VERSION_MIN) {
                throw PpadException(PpadErrorKind.INVALID_ARCHIVE)
            }
            // PGN1: v1–v3 documents carry the old 28-row store; the paged
            // import pads the missing positions empty (GridPaging.padToStore).
            // A document may therefore carry FEWER rows than the store, but
            // never more, and positions stay unique and inside the store.
            val positions = manifest.tiles.map { it.position }
            if (manifest.tiles.size > Tunables.totalTiles ||
                positions.toSet().size != positions.size ||
                positions.any { it !in 0 until Tunables.totalTiles }
            ) {
                throw PpadException(PpadErrorKind.INVALID_ARCHIVE)
            }
            manifest.tiles.forEach { tile ->
                tile.photo?.let { photo ->
                    if (zf.getEntry(photo) == null) throw PpadException(PpadErrorKind.INVALID_ARCHIVE)
                }
                tile.track?.let { track ->
                    if (zf.getEntry(track.file) == null) throw PpadException(PpadErrorKind.INVALID_ARCHIVE)
                }
            }
            extractDir.mkdirs()
            var extracted = 0L
            runCatching {
                entries.forEach { entry ->
                    val target = File(extractDir, entry.name)
                    target.parentFile?.mkdirs()
                    zf.getInputStream(entry).use { input ->
                        target.outputStream().use { output ->
                            val buffer = ByteArray(BUF_SIZE)
                            while (true) {
                                val read = input.read(buffer)
                                if (read < 0) break
                                extracted += read
                                if (extracted > capBytes) {
                                    throw PpadException(PpadErrorKind.TOO_LARGE)
                                }
                                output.write(buffer, 0, read)
                            }
                        }
                    }
                }
            }.getOrElse {
                if (it is PpadException) throw it
                throw PpadException(PpadErrorKind.INVALID_ARCHIVE, it)
            }
            return manifest
        }
    }

    /**
     * The entry-name whitelist of §2.3: `manifest.json`, `photos/…`,
     * `tracks/…`, `backgrounds/…` (BG2 §1); rejects `..` segments, absolute
     * paths and backslashes (zip-slip).
     */
    fun isLegalEntryName(name: String): Boolean {
        if (name == MANIFEST_NAME) return true
        if (!name.startsWith(PHOTOS_PREFIX) && !name.startsWith(TRACKS_PREFIX) &&
            !name.startsWith(BACKGROUNDS_PREFIX)
        ) {
            return false
        }
        if (name.startsWith("/") || name.contains('\\')) return false
        return name.split('/').none { it == ".." || it.isEmpty() }
    }

    const val MANIFEST_NAME = "manifest.json"
    private const val FORMAT_VERSION_MIN = 1
    private const val BUF_SIZE = 16 * 1024
}