package io.github.alexolvin.partypad.media

import android.content.Context
import android.content.Intent
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import io.github.alexolvin.partypad.Diagnostics

/**
 * The result of binding an audio track to a tile (3.3.5): the persistable URI
 * (as a string, stored in the tile), the display name, and the duration in ms.
 */
data class AudioBind(val uri: String, val displayName: String?, val durationMs: Long?)

/**
 * SAF audio import (3.3.5): takes the persistable READ grant on a chosen
 * `OpenDocument` URI, resolves the display name + duration, and can release the
 * grant when the URI is no longer referenced by any tile (3.3.6).
 */
open class AudioImporter(private val context: Context) {

    /** Take the persistable READ grant on [uri], probe the reads, resolve name + duration. */
    open fun bind(uri: Uri): AudioBind {
        grantRead(uri)
        // DS2 §1: a denied document open re-resolves to the MediaStore row —
        // the bind continues through the effective URI.
        val effective = probeReads(uri)
        val bind = AudioBind(
            effective.toString(),
            queryDisplayName(effective),
            queryDurationMs(effective),
        )
        // UX4 §3.1 (FLAC/WAV/OPUS journal): the provider MIME, the byte size and
        // the DISPLAY_NAME extension only — never the file name.
        Diagnostics.log(
            "audio bind mime=${context.contentResolver.getType(effective)}" +
                " size=${querySizeBytes(effective)} ext=${extensionOf(bind.displayName)}",
            effective,
        )
        return bind
    }

    /**
     * WP4 §3.4: bind through a granted tree — the tree grant covers the reads,
     * so no per-document take happens here; the probes and the journal line are
     * the same as in [bind], the URI stored is the one built from the tree.
     */
    open fun bindViaTree(uri: Uri): AudioBind {
        // DS2 §1: the tree-built document URI denies the same way — the
        // re-resolve applies here too.
        val effective = probeReads(uri)
        val bind = AudioBind(
            effective.toString(),
            queryDisplayName(effective),
            queryDurationMs(effective),
        )
        // UX4 §3.1: the provider MIME, the byte size and the DISPLAY_NAME
        // extension only — never the file name.
        Diagnostics.log(
            "audio bind via tree mime=${context.contentResolver.getType(effective)}" +
                " size=${querySizeBytes(effective)} ext=${extensionOf(bind.displayName)}",
            effective,
        )
        return bind
    }

    /**
     * WP4 §3.2: the two read probes at bind, logged separately —
     * `openFileDescriptor("r")` and `openInputStream`. A [SecurityException]
     * from either is rethrown: the caller shows the owner's «Разрешить» dialog
     * (§3.4); any other failure is journaled and the bind continues.
     *
     * DS2 §1: a denied document open first re-resolves through
     * [MediaStoreResolver] — on the owner's S20+ the external-storage provider
     * denies EVERY document open (it lacks «All files access»), while the same
     * file reads through its MediaStore row. The probe returns the URI the
     * reads actually work on (the original on every other device).
     */
    private fun probeReads(uri: Uri): Uri {
        var fdOk = false
        var denied: SecurityException? = null
        try {
            context.contentResolver.openFileDescriptor(uri, "r").use { }
            fdOk = true
        } catch (e: SecurityException) {
            Diagnostics.log("bind probe fd=denied volume=${SafUris.volumeClassOf(uri)}", uri, e)
            denied = e
        } catch (e: Exception) {
            Diagnostics.log("bind probe fd=failed volume=${SafUris.volumeClassOf(uri)}", uri, e)
        }
        if (denied != null) {
            val resolved = MediaStoreResolver.resolveFor(context, uri)
            if (resolved != null) {
                try {
                    context.contentResolver.openFileDescriptor(resolved, "r").use { }
                    Diagnostics.log(
                        "bind probe media-store fd=ok volume=${SafUris.volumeClassOf(resolved)}",
                        resolved,
                    )
                    return resolved
                } catch (e: Exception) {
                    Diagnostics.log(
                        "bind probe media-store fd=failed volume=${SafUris.volumeClassOf(resolved)}",
                        resolved,
                        e,
                    )
                }
            }
            throw denied
        }
        try {
            context.contentResolver.openInputStream(uri).use { }
            Diagnostics.log(
                "bind probe fd=${if (fdOk) "ok" else "failed"} open_in=ok" +
                    " volume=${SafUris.volumeClassOf(uri)}",
                uri,
            )
        } catch (e: SecurityException) {
            Diagnostics.log(
                "bind probe open_in=denied fd=${if (fdOk) "ok" else "failed"}" +
                    " volume=${SafUris.volumeClassOf(uri)}",
                uri,
                e,
            )
            throw e
        } catch (e: Exception) {
            Diagnostics.log(
                "bind probe open_in=failed fd=${if (fdOk) "ok" else "failed"}" +
                    " volume=${SafUris.volumeClassOf(uri)}",
                uri,
                e,
            )
        }
        return uri
    }

    /** The DISPLAY_NAME extension only (UX4 §3.1: never the file name). */
    private fun extensionOf(displayName: String?): String =
        displayName?.substringAfterLast('.', "")?.takeIf { it.isNotEmpty() } ?: "?"

    /** The `SIZE` column of the document (null when the provider omits it). */
    private fun querySizeBytes(uri: Uri): Long? =
        try {
            context.contentResolver.query(uri, null, null, null, null)?.use { c ->
                val idx = c.getColumnIndex(OpenableColumns.SIZE)
                if (idx >= 0 && c.moveToFirst()) c.getLong(idx) else null
            }
        } catch (e: Exception) {
            null
        }

    /**
     * Persist the READ grant (3.3.5: `takePersistableUriPermission(READ)`).
     * UX2 §2.1 / WP4 §3.2: the take result is journaled — `ok persisted=…` or
     * the exception class + message — with the authority and the volume class,
     * never the URI (a grant that does not stick is the B1 hypothesis: the tile
     * later fails [io.github.alexolvin.partypad.data.AudioAvailability]).
     */
    fun grantRead(uri: Uri) {
        try {
            takePersistable(uri)
        } catch (e: Exception) {
            // WP4 §3.2: the result of the take is the journal — ok, or class + message.
            Diagnostics.log("persistable grant take failed", uri, e)
            throw e
        }
        // WP4 §3.2: whether the URI is in persistedUriPermissions right after
        // the take, plus the volume class (primary / non-primary, no path).
        Diagnostics.log(
            "persistable grant take ok persisted=${SafUris.hasPersistedRead(context.contentResolver, uri)}" +
                " volume=${SafUris.volumeClassOf(uri)}",
            uri,
        )
    }

    /**
     * The persistable take itself (3.3.5) — the single provider seam both
     * [grantRead] and [TreeAccess.grantTree] (WP4 §3.4) go through, so an
     * instrumented fake can deny the document take while granting the tree.
     */
    open fun takePersistable(uri: Uri) {
        context.contentResolver.takePersistableUriPermission(
            uri,
            Intent.FLAG_GRANT_READ_URI_PERMISSION,
        )
    }

    /** Release the READ grant (3.3.6: freed when the URI is no longer used). */
    fun release(uri: String) {
        try {
            context.contentResolver.releasePersistableUriPermission(
                Uri.parse(uri),
                Intent.FLAG_GRANT_READ_URI_PERMISSION,
            )
        } catch (e: Exception) {
            // Already released / never granted — nothing to do.
        }
    }

    /** The `DISPLAY_NAME` of the document (fallback: last path segment). */
    fun queryDisplayName(uri: Uri): String? =
        try {
            context.contentResolver.query(uri, null, null, null, null)?.use { c ->
                val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0 && c.moveToFirst()) c.getString(idx) else null
            } ?: uri.lastPathSegment
        } catch (e: Exception) {
            uri.lastPathSegment
        }

    /**
     * Duration in ms via [MediaMetadataRetriever] (null when it cannot be read).
     * `extractMetadata(int)` needs API 30 (the older `getMetadata(String)` is gone
     * from the compile SDK); on API 29 the duration is simply unavailable (null),
     * so the clip end bound degrades gracefully to "end of file".
     */
    fun queryDurationMs(uri: Uri): Long? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            // UX4 §3.1: the journal records WHICH API resolved the duration.
            Diagnostics.log("duration api=MediaMetadataRetriever unavailable (API<30)", uri)
            return null
        }
        return try {
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(context, uri)
                val ms = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                    ?.toLongOrNull()
                Diagnostics.log("duration api=MediaMetadataRetriever ms=$ms", uri)
                ms
            } finally {
                try {
                    retriever.release()
                } catch (e: Exception) {
                    // ignore
                }
            }
        } catch (e: Exception) {
            // UX4 §3.1: a duration-resolve failure is part of the journal.
            Diagnostics.log("duration api=MediaMetadataRetriever failed", uri, e)
            null
        }
    }
}
