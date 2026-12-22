package io.github.alexolvin.partypad.backup

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.util.Log
import io.github.alexolvin.partypad.BuildConfig
import io.github.alexolvin.partypad.config.AppBackground
import io.github.alexolvin.partypad.config.Tunables
import io.github.alexolvin.partypad.data.SettingsDataStore
import io.github.alexolvin.partypad.data.TileRepository
import io.github.alexolvin.partypad.domain.GridPaging
import io.github.alexolvin.partypad.domain.PhotoTransform
import io.github.alexolvin.partypad.domain.Tile
import io.github.alexolvin.partypad.domain.TileColor
import io.github.alexolvin.partypad.media.MediaStoreResolver
import io.github.alexolvin.partypad.media.SafUris
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileNotFoundException
import java.io.InputStream
import java.io.OutputStream
import java.time.Instant
import java.util.Locale
import java.util.zip.ZipInputStream

/**
 * The `.ppad` export/import facade (UX3 §2): one place that turns the tile
 * store + the exportable settings into an archive and back.
 *
 * Export reads every tile (the store always holds [Tunables.totalTiles] rows)
 * and writes one ZIP document; a track whose source cannot be opened is
 * exported WITHOUT its file (§2.2) and counted in [ExportOutcome.missingTracks].
 * The active disk background picture (BG2 §1) travels under `backgrounds/`
 * with its `disk:` key.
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
            // UX11 §4: the document write can die the same way the read does
            // (a full cache, a dying provider) — the raw throw used to escape
            // the UI's PpadException catch; now it is typed with its cause.
            val out = try {
                context.contentResolver.openOutputStream(uri)
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                Log.e(TAG, "exportTo: openOutputStream failed, uri=$uri", t)
                throw PpadException(kindOf(t), t)
            } ?: run {
                Log.e(TAG, "exportTo: openOutputStream returned null, uri=$uri")
                throw PpadException(PpadErrorKind.IO_FAILED)
            }
            out.use {
                try {
                    exportToStream(it, onProgress)
                } catch (t: Throwable) {
                    if (t is PpadException || t is CancellationException) throw t
                    Log.e(TAG, "exportTo: write failed, uri=$uri", t)
                    throw PpadException(kindOf(t), t)
                }
            }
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
            // BG2 §1: the active disk background picture travels with the
            // archive; a colour/image background adds nothing.
            exportBackground(snapshot.bgColor, media)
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
                    eqDbX10 = tile.eqDbX10,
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
                gridPages = snapshot.gridPages,
                themeMode = snapshot.themeMode,
                bgColor = snapshot.bgColor,
                pageNames = snapshot.pageNames,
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
     * BG2 §1: the active disk background as `backgrounds/<name>.jpg`, or
     * nothing when the background is not a disk picture or its file is gone —
     * the key then travels alone and the import falls back to the auto pair.
     */
    private fun exportBackground(
        bgColor: String?,
        media: MutableList<PpadArchive.MediaEntry>,
    ) {
        val name = AppBackground.diskNameOf(bgColor) ?: return
        val file = File(context.filesDir, Tunables.bgImagesDir)
            .resolve("$name.jpg")
            .takeIf { it.isFile }
            ?: return
        val measured = runCatching { PpadArchive.measure(file.inputStream()) }.getOrNull()
            ?: return
        val zipName = PpadArchive.BACKGROUNDS_PREFIX + file.name
        media += PpadArchive.MediaEntry(zipName, measured.first, measured.second) {
            file.inputStream()
        }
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

    /**
     * EQ1 (owner 2026-12-13): the archive format version of [uri] without
     * importing it. The Settings import appends a «this backup predates the
     * equalizer» note when the document is v1–v2 — their manifests carry no
     * `eq_db_x10` at all, so the zero EQ after such an import is the file's
     * content, not a lost setting. The manifest is the archive's first entry,
     * so the sequential zip read stops right after it; `null` when the
     * document cannot be opened or its manifest does not parse (the note is a
     * hint, never an import failure).
     */
    suspend fun peekFormatVersion(uri: Uri): Int? = withContext(Dispatchers.IO) {
        try {
            openImportStream(uri).use { input ->
                ZipInputStream(input.buffered()).use { zip ->
                    val entry = zip.nextEntry
                        ?: return@withContext null
                    if (entry.name != PpadArchive.MANIFEST_NAME) return@withContext null
                    val manifest = org.json.JSONObject(String(zip.readBytes(), Charsets.UTF_8))
                    manifest.optInt("format_version", -1).takeIf { it > 0 }
                }
            }
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            Log.w(TAG, "peekFormatVersion: unreadable document, uri=$uri", t)
            null
        }
    }

    /** Imports the document [uri] (an ACTION_OPEN_DOCUMENT target); returns the
     *  number of tile rows replaced. Throws [PpadException] on any rejection. */
    suspend fun importFrom(uri: Uri): Int = withContext(Dispatchers.IO) {
        // UX10: SAF can throw raw (SecurityException once a grant expires,
        // FileNotFoundException); the UI renders only PpadException, so a raw
        // throw here escaped the catch and crashed the app.
        // UX11 §4: a provider can also deny ITS OWN hop (the Downloads provider
        // on One UI refuses its MediaStore delegation), so the open has
        // fallbacks of its own before the failure is reported.
        val input = openImportStream(uri)
        input.use { importFromStream(it) }
    }

    /**
     * UX11 §4: opens [uri] for import — the resolver first (the SAF grant),
     * then, when the provider denies the open, the file's own path (a
     * Downloads `raw:` or an external-storage `primary:` document id), then
     * the external-storage provider itself (the same document id, opened by
     * `com.android.externalstorage` without the MediaStore hop that denied
     * the first provider), then its MediaStore Files row (the DS2 §1 trick,
     * extended to non-audio documents), and last the MediaStore row named
     * by the provider's own denial message (REL4 E5(B)). The FIRST failure
     * is the one reported: it is the cause the user sees, mapped by
     * [kindOf].
     */
    private fun openImportStream(uri: Uri): InputStream {
        // REL4 §1: the picked uri and its authority in logcat — the diagnosis
        // names the provider the picker answered with, per import.
        Log.i(TAG, "openImportStream: uri=$uri authority=${uri.authority}")
        if (uri.scheme == "file") {
            val path = uri.path
            if (path == null) throw PpadException(PpadErrorKind.NOT_FOUND)
            return try {
                File(path).inputStream()
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                Log.e(TAG, "importFrom: file open failed, path=$path", t)
                throw PpadException(kindOf(t), t)
            }
        }
        var first: Throwable? = null
        fun remember(t: Throwable) {
            if (first == null) first = t
        }
        try {
            val stream = context.contentResolver.openInputStream(uri)
            if (stream != null) {
                // REL4 §1.5: the resolver open of the picker's own uri — the
                // verbatim result of the first chain step, success included.
                Log.i(TAG, "importFrom: opened via resolver grant, uri=$uri")
                return stream
            }
            remember(PpadException(PpadErrorKind.IO_FAILED))
            Log.e(TAG, "importFrom: openInputStream returned null, uri=$uri")
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            remember(t)
            Log.e(TAG, "importFrom: openInputStream failed, uri=$uri", t)
        }
        val path = SafUris.rawPathOf(uri)
        if (path != null && File(path).isFile) {
            try {
                val stream = File(path).inputStream()
                Log.i(TAG, "importFrom: opened via direct path after provider denial, path=$path")
                return stream
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                remember(t)
                Log.e(TAG, "importFrom: direct path open failed, path=$path", t)
            }
        }
        // Scoped storage denies the POSIX open of a file the app neither owns
        // nor can see in its MediaStore view (EACCES); the external-storage
        // provider still opens it itself on the primary volume.
        if (path != null) {
            val docId = SafUris.storageDocIdOf(path)
            if (docId != null) {
                val extUri =
                    DocumentsContract.buildDocumentUri(SafUris.DOCUMENTS_AUTHORITY, docId)
                try {
                    val stream = context.contentResolver.openInputStream(extUri)
                    if (stream != null) {
                        Log.i(TAG, "importFrom: opened via external-storage provider after provider denial, uri=$extUri")
                        return stream
                    }
                    remember(PpadException(PpadErrorKind.IO_FAILED))
                } catch (t: Throwable) {
                    if (t is CancellationException) throw t
                    remember(t)
                    Log.e(TAG, "importFrom: external-storage provider open failed, uri=$extUri", t)
                }
            }
        }
        if (path != null) {
            val mediaUri = MediaStoreResolver.resolvePathToFilesUri(context, path)
            if (mediaUri != null) {
                try {
                    val stream = context.contentResolver.openInputStream(mediaUri)
                    if (stream != null) {
                        Log.i(TAG, "importFrom: opened via MediaStore row after provider denial, uri=$mediaUri")
                        return stream
                    }
                    remember(PpadException(PpadErrorKind.IO_FAILED))
                } catch (t: Throwable) {
                    if (t is CancellationException) throw t
                    remember(t)
                    Log.e(TAG, "importFrom: MediaStore row open failed, uri=$mediaUri", t)
                }
            }
        }
        // REL4 E5(B): the provider's denial names the exact MediaStore row it
        // failed on («… has no access to content://media/…»). Open that row
        // directly — the media provider reads the file with its own access,
        // and the row uri is volume-agnostic (an SD row arrives the same
        // way). A plain insert cannot adopt a foreign file: R+ dedups by
        // name and points the new row at a «name (1).ext» sibling that is
        // never created (E5 run 7 → ENOENT), so the denial message is the
        // only carrier of the foreign row's id.
        val denialMsg = first?.message
        val rowStart = if (denialMsg != null) denialMsg.indexOf("content://media/") else -1
        if (denialMsg != null && rowStart >= 0) {
            val rowUri = denialMsg.substring(rowStart).takeWhile { it.isLetterOrDigit() || it in "/._:%-" }
            try {
                val stream = context.contentResolver.openInputStream(Uri.parse(rowUri))
                if (stream != null) {
                    Log.i(TAG, "importFrom: opened via MediaStore row from denial message, uri=$rowUri")
                    return stream
                }
                remember(PpadException(PpadErrorKind.IO_FAILED))
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                remember(t)
                Log.e(TAG, "importFrom: denial-message row open failed, uri=$rowUri", t)
            }
        }
        val failure = first ?: PpadException(PpadErrorKind.IO_FAILED)
        throw PpadException(kindOf(failure), failure)
    }

    /**
     * UX11 §4: the cause of a failed open/export as a user-facing kind. ENOSPC
     * arrives as an IOException (or a FileNotFoundException) whose message is
     * the only carrier of «no space», so the message chain is checked before
     * the exception types.
     */
    private fun kindOf(t: Throwable): PpadErrorKind {
        if (t is OutOfMemoryError) return PpadErrorKind.NO_SPACE
        var c: Throwable? = t
        while (c != null) {
            if (c.message?.contains("no space", ignoreCase = true) == true) {
                return PpadErrorKind.NO_SPACE
            }
            c = c.cause
        }
        return when (t) {
            is SecurityException -> PpadErrorKind.NO_ACCESS
            is FileNotFoundException -> PpadErrorKind.NOT_FOUND
            else -> PpadErrorKind.IO_FAILED
        }
    }

    /**
     * Imports an archive from [input]. Validation happens before ANY state
     * change; the apply phase moves the files, replaces every tile row in one
     * Room transaction and replaces the settings — and rolls all of it back on
     * failure (rows restored from the in-memory copy, stashed files renamed
     * back, temp directories deleted).
     */
    suspend fun importFromStream(input: InputStream): Int = withContext(Dispatchers.IO) {
        // UX10: the staging phase must not leak raw exceptions — a full cache
        // or a dying SAF stream used to escape SettingsScreen's PpadException
        // catch (SettingsScreen.kt:557) and crash the app.
        val stage = try {
            File.createTempFile("ppad-stage", ".zip", context.cacheDir)
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            Log.e(TAG, "importFromStream: createTempFile failed, cacheDir=${context.cacheDir}", t)
            throw PpadException(kindOf(t), t)
        }
        val extractDir = File(context.cacheDir, "ppad-extract")
        try {
            try {
                PpadArchive.stageToTempFile(input, stage, Tunables.ppadMaxUncompressedBytes)
            } catch (t: Throwable) {
                if (t is PpadException || t is CancellationException) throw t
                Log.e(TAG, "importFromStream: staging failed", t)
                throw PpadException(kindOf(t), t)
            }
            val manifest = PpadArchive.validateAndExtract(
                stage, extractDir, Tunables.ppadMaxUncompressedBytes,
            )
            val newTiles = try {
                // PGN1: a v1–v3 document carries the old 28-row store; pad the
                // missing positions empty so the written set is the full
                // paged store (the same shape ensureStoreSize guarantees).
                GridPaging.padToStore(manifest.tiles.map { it.toTile() })
            } catch (t: Throwable) {
                throw PpadException(PpadErrorKind.INVALID_ARCHIVE, t)
            }
            applyImport(manifest, newTiles, extractDir)
            // The count is the replaced rows — the full padded store, not the
            // archive's own tile count (a v1–v3 document carries 28).
            newTiles.size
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
        // UX10 §2.1: values outside the current ranges (and NaN, which a
        // hand-edited document can carry) are clamped to the gesture limits —
        // the same clamp the editor applies (UX6 §2, UX7 volume clamp).
        photoTransform = PhotoTransform.clamp(
            PhotoTransform(
                if (photoScale.isFinite()) photoScale else 1f,
                if (photoOffsetX.isFinite()) photoOffsetX else 0f,
                if (photoOffsetY.isFinite()) photoOffsetY else 0f,
            ),
        ),
        fadeInMs = fadeInMs.coerceIn(Tunables.fadeInMinMs, Tunables.fadeInMaxMs),
        fadeOutMs = fadeOutMs.coerceIn(Tunables.fadeOutMinMs, Tunables.fadeOutMaxMs),
        gainDbX10 = gainDbX10.coerceIn(Tunables.gainMinDbX10, Tunables.gainMaxDbX10),
        // UX12 §2: the parse-time clamp already ran in toManifest; this is the
        // belt-and-braces next to the gain clamp for programmatically built
        // manifests (999 → 200).
        eqDbX10 = eqDbX10.map { it.coerceIn(Tunables.eqMinDbX10, Tunables.eqMaxDbX10) },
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
        // BG2 §1: the disk background directory — the imported picture lands
        // here under its own name, like the tile media.
        val bgDir = File(context.filesDir, Tunables.bgImagesDir).apply { mkdirs() }
        val bgName = AppBackground.diskNameOf(manifest.bgColor)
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
            bgName?.let { name ->
                val src = File(extractDir, PpadArchive.BACKGROUNDS_PREFIX + "$name.jpg")
                if (src.isFile) moved += copyInto(src, bgDir, moved, stashed)
            }
            tileRepository.replaceWith(newTiles)
            rowsReplaced = true
            settings.applySnapshot(
                SettingsDataStore.Snapshot(
                    gridLong = manifest.gridLong ?: Tunables.gridLongDefault,
                    gridShort = manifest.gridShort ?: Tunables.gridShortDefault,
                    // PGN1: a hand-edited document can carry any page count —
                    // clamp to the stepper range at the import boundary.
                    gridPages = (manifest.gridPages ?: Tunables.gridPagesDefault)
                        .coerceIn(Tunables.gridPagesMin, Tunables.gridPagesMax),
                    themeMode = manifest.themeMode,
                    bgColor = manifest.bgColor,
                    // PGN2: names are display-only preferences; a document
                    // without the key simply renames nothing.
                    pageNames = manifest.pageNames,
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
            if (t !is PpadException) Log.e(TAG, "applyImport: failed, rolling back", t)
            throw if (t is PpadException) t else PpadException(kindOf(t), t)
        }
        pruneUnreferenced(tracksDir, manifest.tiles.mapNotNull { it.track?.file?.let(::File)?.name })
        pruneUnreferenced(photosDir, manifest.tiles.mapNotNull { it.photo?.let(::File)?.name })
        // BG2 §1: only the imported picture survives — the device's other disk
        // backgrounds are not referenced by the document.
        pruneUnreferenced(bgDir, listOfNotNull(bgName?.let { "$it.jpg" }))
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
                Log.e(TAG, "copyInto: rename to stash failed, target=${target.path}")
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