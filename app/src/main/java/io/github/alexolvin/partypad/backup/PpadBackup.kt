package io.github.alexolvin.partypad.backup

import android.content.Context
import android.net.Uri
import android.util.Log
import io.github.alexolvin.partypad.BuildConfig
import io.github.alexolvin.partypad.config.Tunables
import io.github.alexolvin.partypad.data.SettingsDataStore
import io.github.alexolvin.partypad.data.TileRepository
import io.github.alexolvin.partypad.domain.PhotoTransform
import io.github.alexolvin.partypad.domain.Tile
import io.github.alexolvin.partypad.domain.TileColor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileNotFoundException
import java.io.InputStream
import java.io.OutputStream
import java.time.Instant
import java.util.Locale

/**
 * The `.ppad` export/import facade (UX3 §2): one place that turns the tile
 * store + the exportable settings into an archive and back.
 *
 * Export reads every tile (the store always holds [Tunables.totalTiles] rows)
 * and writes one ZIP document; a track whose source cannot be opened is
 * exported WITHOUT its file (§2.2) and counted in [ExportOutcome.missingTracks].
 *
 * Import validates BEFORE any state change (§2.3), then moves the files and
 * replaces the tiles in a single Room transaction; any failure rolls the files
 * and the rows back, so the app is left exactly as it was. Imported tracks are
 * referenced by `Uri.fromFile(...)` under `filesDir/tracks/` — they no longer
 * depend on SAF grants.
 */
class PpadBackup(
    private val context: Context,
    private val tileRepository: TileRepository,
    private val settings: SettingsDataStore,
) {

    /** Export result: tiles written and tiles whose track could not be read (§2.2). */
    data class ExportOutcome(val exportedTiles: Int, val missingTracks: Int)

    // --- Export (2.2) ---------------------------------------------------------

    /** Writes the archive to the document [uri] (an ACTION_CREATE_DOCUMENT target). */
    suspend fun exportTo(uri: Uri, onProgress: (Int, Int) -> Unit): ExportOutcome =
        withContext(Dispatchers.IO) {
            val out = context.contentResolver.openOutputStream(uri)
                ?: throw PpadException(PpadErrorKind.IO_FAILED)
            out.use { exportToStream(it, onProgress) }
        }

    /**
     * Writes the archive to [out]. Each media item is measured first (one pass
     * for the STORED size + crc-32, [PpadArchive.measure]) and then re-opened
     * for the write pass; a dead track source degrades to «tile without track»
     * instead of failing the whole export.
     */
    suspend fun exportToStream(out: OutputStream, onProgress: (Int, Int) -> Unit): ExportOutcome =
        withContext(Dispatchers.IO) {
            val tiles = tileRepository.loadAll()
            val snapshot = settings.snapshot()
            val media = mutableListOf<PpadArchive.MediaEntry>()
            val manifestTiles = mutableListOf<PpadTileEntry>()
            var missingTracks = 0
            tiles.forEachIndexed { index, tile ->
                val n = tile.position
                val photoName = exportPhoto(tile, n, media)
                val trackEntry = exportTrack(tile, n, media) { missingTracks++ }
                manifestTiles += PpadTileEntry(
                    position = n,
                    name = tile.name,
                    colorKey = tile.color.key,
                    audioDisplayName = tile.audioDisplayName,
                    audioDurationMs = tile.audioDurationMs,
                    startMs = tile.startMs,
                    endMs = tile.endMs,
                    photoScale = tile.photoTransform.scale,
                    photoOffsetX = tile.photoTransform.offsetX,
                    photoOffsetY = tile.photoTransform.offsetY,
                    fadeInMs = tile.fadeInMs,
                    fadeOutMs = tile.fadeOutMs,
                    gainDbX10 = tile.gainDbX10,
                    photo = photoName,
                    track = trackEntry,
                )
                onProgress(index + 1, tiles.size)
            }
            val manifest = PpadManifest(
                format = PpadArchive.FORMAT_TAG,
                formatVersion = Tunables.ppadFormatVersion,
                appVersion = BuildConfig.VERSION_NAME,
                createdUtc = Instant.now().toString(),
                gridLong = snapshot.gridLong,
                gridShort = snapshot.gridShort,
                themeMode = snapshot.themeMode,
                bgColor = snapshot.bgColor,
                tiles = manifestTiles,
            )
            PpadArchive.build(out, manifest.toJsonObject().toString(), media)
            ExportOutcome(exportedTiles = tiles.size, missingTracks = missingTracks)
        }

    /** The tile photo (a file under `filesDir`) as `photos/<n>.jpg`, or null. */
    private fun exportPhoto(
        tile: Tile,
        n: Int,
        media: MutableList<PpadArchive.MediaEntry>,
    ): String? {
        val file = tile.photoPath
            ?.let { File(context.filesDir, it) }
            ?.takeIf { it.isFile }
            ?: return null
        val measured = runCatching { PpadArchive.measure(file.inputStream()) }.getOrNull()
            ?: return null
        val zipName = PpadArchive.PHOTOS_PREFIX + n + ".jpg"
        media += PpadArchive.MediaEntry(zipName, measured.first, measured.second) { file.inputStream() }
        return zipName
    }

    /**
     * The tile track as `tracks/<n>.<ext>` with its metadata, or null when the
     * source cannot be opened (file removed, grant lost — §2.2). [onMissing]
     * counts those tiles for the result message.
     */
    private fun exportTrack(
        tile: Tile,
        n: Int,
        media: MutableList<PpadArchive.MediaEntry>,
        onMissing: () -> Unit,
    ): PpadTrackEntry? {
        val uri = tile.audioUri?.let(Uri::parse) ?: return null
        val measured = runCatching { PpadArchive.measure(openTrackStream(uri)) }.getOrNull()
        if (measured == null) {
            onMissing()
            return null
        }
        val zipName = PpadArchive.TRACKS_PREFIX + n + "." + trackExtension(uri)
        media += PpadArchive.MediaEntry(zipName, measured.first, measured.second) {
            openTrackStream(uri)
        }
        return PpadTrackEntry(zipName, tile.audioDisplayName, tile.audioDurationMs)
    }

    private fun openTrackStream(uri: Uri): InputStream {
        if (uri.scheme == "file") {
            val path = uri.path ?: throw FileNotFoundException("track source unreadable")
            return File(path).inputStream()
        }
        return context.contentResolver.openInputStream(uri)
            ?: throw FileNotFoundException("track source unreadable")
    }

    /** §2.2: the archive extension follows the source MIME; `file://` tracks
     *  keep the extension they were imported with (it is part of their name). */
    private fun trackExtension(uri: Uri): String {
        if (uri.scheme == "file") {
            return uri.path?.extensionOrNull() ?: UNKNOWN_EXTENSION
        }
        val mime = runCatching { context.contentResolver.getType(uri) }.getOrNull()
        return MIME_EXTENSIONS[mime]
            ?: uri.lastPathSegment?.extensionOrNull()
            ?: UNKNOWN_EXTENSION
    }

    private fun String.extensionOrNull(): String? =
        substringAfterLast('.', "").lowercase(Locale.ROOT).takeIf { it.isNotEmpty() }

    // --- Import (2.3) ---------------------------------------------------------

    /** Imports the document [uri] (an ACTION_OPEN_DOCUMENT target); returns the
     *  number of tile rows replaced. Throws [PpadException] on any rejection. */
    suspend fun importFrom(uri: Uri): Int = withContext(Dispatchers.IO) {
        val input = context.contentResolver.openInputStream(uri)
            ?: throw PpadException(PpadErrorKind.IO_FAILED)
        input.use { importFromStream(it) }
    }

    /**
     * Imports an archive from [input]. Validation happens before ANY state
     * change; the apply phase moves the files, replaces every tile row in one
     * Room transaction and replaces the settings — and rolls all of it back on
     * failure (rows restored from the in-memory copy, stashed files renamed
     * back, temp directories deleted).
     */
    suspend fun importFromStream(input: InputStream): Int = withContext(Dispatchers.IO) {
        val stage = File.createTempFile("ppad-stage", ".zip", context.cacheDir)
        val extractDir = File(context.cacheDir, "ppad-extract")
        try {
            PpadArchive.stageToTempFile(input, stage, Tunables.ppadMaxUncompressedBytes)
            val manifest = PpadArchive.validateAndExtract(
                stage, extractDir, Tunables.ppadMaxUncompressedBytes,
            )
            val newTiles = try {
                manifest.tiles.map { it.toTile() }
            } catch (t: Throwable) {
                throw PpadException(PpadErrorKind.INVALID_ARCHIVE, t)
            }
            applyImport(manifest, newTiles, extractDir)
            manifest.tiles.size
        } finally {
            stage.delete()
            extractDir.deleteRecursively()
        }
    }

    private fun PpadTileEntry.toTile(): Tile = Tile(
        position = position,
        name = name,
        color = TileColor.fromKey(colorKey),
        photoPath = photo,
        audioUri = track?.let { Uri.fromFile(File(context.filesDir, it.file)).toString() },
        audioDisplayName = audioDisplayName,
        audioDurationMs = audioDurationMs,
        startMs = startMs,
        endMs = endMs,
        photoTransform = PhotoTransform(photoScale, photoOffsetX, photoOffsetY),
        fadeInMs = fadeInMs,
        fadeOutMs = fadeOutMs,
        gainDbX10 = gainDbX10,
        updatedAt = System.currentTimeMillis(),
    )

    /**
     * The apply phase: files first (an existing target is stashed as `<name>.old`
     * instead of being overwritten, so a failure can restore it byte-for-byte),
     * then one Room transaction for the rows and one edit for the settings.
     */
    private suspend fun applyImport(
        manifest: PpadManifest,
        newTiles: List<Tile>,
        extractDir: File,
    ) {
        val oldTiles = tileRepository.loadAll()
        val tracksDir = File(context.filesDir, Tunables.ppadTracksDir).apply { mkdirs() }
        val photosDir = File(context.filesDir, Tunables.ppadPhotosDir).apply { mkdirs() }
        val moved = mutableListOf<File>()
        val stashed = mutableListOf<Pair<File, File>>()
        var rowsReplaced = false
        try {
            manifest.tiles.forEach { entry ->
                entry.track?.let { track ->
                    moved += copyInto(File(extractDir, track.file), tracksDir, moved, stashed)
                }
                entry.photo?.let { photo ->
                    moved += copyInto(File(extractDir, photo), photosDir, moved, stashed)
                }
            }
            tileRepository.replaceWith(newTiles)
            rowsReplaced = true
            settings.applySnapshot(
                SettingsDataStore.Snapshot(
                    gridLong = manifest.gridLong ?: Tunables.gridLongDefault,
                    gridShort = manifest.gridShort ?: Tunables.gridShortDefault,
                    themeMode = manifest.themeMode,
                    bgColor = manifest.bgColor,
                ),
            )
        } catch (t: Throwable) {
            if (rowsReplaced) {
                runCatching { tileRepository.replaceWith(oldTiles) }
                    .onFailure { Log.w(TAG, "row rollback failed", it) }
            }
            moved.forEach { it.delete() }
            stashed.forEach { (stash, original) ->
                if (!stash.renameTo(original)) Log.w(TAG, "file rollback failed: ${original.name}")
            }
            throw if (t is PpadException) t else PpadException(PpadErrorKind.IO_FAILED, t)
        }
        pruneUnreferenced(tracksDir, manifest.tiles.mapNotNull { it.track?.file?.let(::File)?.name })
        pruneUnreferenced(photosDir, manifest.tiles.mapNotNull { it.photo?.let(::File)?.name })
    }

    /** Copies [source] into [dir] under its own name; an existing target is
     *  renamed to `<name>.old` first (recorded in [stashed] for rollback). */
    private fun copyInto(
        source: File,
        dir: File,
        moved: MutableList<File>,
        stashed: MutableList<Pair<File, File>>,
    ): File {
        val target = File(dir, source.name)
        if (target.exists()) {
            val stash = File(dir, source.name + ".old")
            if (!target.renameTo(stash)) {
                throw PpadException(PpadErrorKind.IO_FAILED)
            }
            stashed += stash to target
        }
        source.copyTo(target, overwrite = true)
        return target
    }

    /** Success-only cleanup: delete files under [dir] the new tile set does not
     *  reference (replaced tiles' photos, stale tracks, `.old` stashes). */
    private fun pruneUnreferenced(dir: File, referencedNames: List<String>) {
        val keep = referencedNames.toSet()
        dir.listFiles()?.forEach { file ->
            if (file.isFile && file.name !in keep) {
                if (!file.delete()) Log.w(TAG, "prune failed: ${file.name}")
            }
        }
    }

    private companion object {
        const val TAG = "PP_PPAD"
        const val UNKNOWN_EXTENSION = "bin"

        /** §2.2 MIME → archive extension (the common audio types SAF reports). */
        val MIME_EXTENSIONS = mapOf(
            "audio/mpeg" to "mp3",
            "audio/mp3" to "mp3",
            "audio/mp4" to "m4a",
            "audio/x-m4a" to "m4a",
            "audio/ogg" to "ogg",
            "application/ogg" to "ogg",
            "audio/opus" to "opus",
            "audio/flac" to "flac",
            "audio/x-flac" to "flac",
            "audio/wav" to "wav",
            "audio/x-wav" to "wav",
            "audio/wave" to "wav",
            "audio/aac" to "aac",
            "audio/amr" to "amr",
            "audio/3gpp" to "3gp",
        )
    }
}