package io.github.alexolvin.partypad.audio

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.util.Log

/**
 * (size, mtime) for a media Uri — the cache-validity pair shared by the
 * `waveform_peaks` cache table (U2 Rule 1: one mechanism).
 *
 * [android.media.MediaExtractor.setDataSource] accepts both `content://`
 * (production SAF URIs) and `file://` (instrumented tests copy the bundled
 * fixtures into filesDir), so the stats path accepts both as well —
 * `ContentResolver.query` is content-scheme only.
 */
fun uriFileStats(context: Context, uri: Uri): Pair<Long, Long>? {
    if (uri.scheme == "file") {
        val path = uri.path ?: return null
        val f = java.io.File(path)
        return if (f.exists()) f.length() to f.lastModified() else null
    }
    return try {
        context.contentResolver.query(uri, null, null, null, null)?.use { c ->
            val sizeIdx = c.getColumnIndex(OpenableColumns.SIZE)
            // DS2 §1: a MediaStore row has no `last_modified` (the SAF document
            // column) — its mtime column is MediaStore's `date_modified`.
            val modIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
                .let { if (it >= 0) it else c.getColumnIndex(MODIFIED_TIME_FALLBACK) }
            if (c.moveToFirst() && sizeIdx >= 0 && modIdx >= 0) {
                c.getLong(sizeIdx) to c.getLong(modIdx)
            } else {
                null
            }
        }
    } catch (e: Exception) {
        Log.w(TAG, "uriFileStats: content query failed for $uri", e)
        null
    }
}

/** The MediaStore mtime column (deprecated constant, the only one it has). */
@Suppress("DEPRECATION")
private val MODIFIED_TIME_FALLBACK = MediaStore.MediaColumns.DATE_MODIFIED

private const val TAG = "PP_FILESTATS"