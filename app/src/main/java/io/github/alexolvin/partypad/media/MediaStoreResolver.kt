package io.github.alexolvin.partypad.media

import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.storage.StorageManager
import android.provider.MediaStore
import android.provider.OpenableColumns

/**
 * DS2 §1 (S20+ 2026-12-10): the external-storage provider opens documents
 * through MediaStore and needs «All files access» for that — on the owner's
 * S20+ the appops of com.android.externalstorage show
 * `MANAGE_EXTERNAL_STORAGE: deny`, so EVERY app gets
 * `SecurityException: com.android.externalstorage has no access to <uri>` on a
 * picked document URI (DS2 runs 1–3: both volumes, both formats, direct and
 * via tree — the grants take fine, the first open denies), while the same file
 * reads through its MediaStore URI (FormatVolumeLoadTest 10/10; Anki-Android
 * #22822/#22851 — the same message on Android 12+ Samsungs). Re-resolve a
 * picked document to its MediaStore row so the bind can proceed.
 */
object MediaStoreResolver {

    /**
     * The MediaStore audio URI of the document [docUri], or null when no row
     * matches (the file is not indexed — the caller keeps its original failure).
     */
    fun resolveFor(context: Context, docUri: Uri): Uri? {
        val docId = SafUris.docIdOf(docUri) ?: return null
        val rel = docId.substringAfter(':', "")
        if (rel.isEmpty()) return null
        for (root in volumeRoots(context)) {
            // DATA is the absolute path — a row can only match the right volume.
            resolveForPath(context, "$root/$rel")?.let { return it }
        }
        // The DATA selection is deprecated since API 30 — fall back to the
        // name + exact byte size of the document.
        val name = rel.substringAfterLast('/')
        val size = querySize(context, docUri)
        return if (name.isNotEmpty() && size != null && size > 0) {
            queryByNameAndSize(context, name, size)
        } else {
            null
        }
    }

    /**
     * UX11 §4: the MediaStore **Files** URI of the file at [path], or null
     * when no row matches. A `.ppad` document is not audio, so [resolveFor]'s
     * Audio collection never sees it; on One UI the picked provider (the
     * Downloads one, for files under Download/) denies its own MediaStore hop
     * instead, and the app re-resolves the path against Files itself.
     */
    fun resolvePathToFilesUri(context: Context, path: String): Uri? {
        val base = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL)
        return try {
            context.contentResolver.query(
                base,
                arrayOf(MediaStore.Files.FileColumns._ID),
                "${MediaStore.MediaColumns.DATA}=?",
                arrayOf(path),
                null,
            )?.use { c ->
                if (c.moveToFirst()) {
                    Uri.withAppendedPath(base, c.getLong(0).toString())
                } else {
                    null
                }
            }
        } catch (e: Exception) {
            null
        }
    }

    /** Every mounted storage root of this device (internal + SD + …).
     *  [StorageVolume.getDirectory] needs API 30; below that the DATA
     *  selection is skipped and [resolveFor] falls back to name + size. */
    private fun volumeRoots(context: Context): List<String> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return emptyList()
        val sm = context.getSystemService(StorageManager::class.java)
        return sm?.storageVolumes?.mapNotNull { it.directory?.absolutePath }.orEmpty()
    }

    private fun resolveForPath(context: Context, path: String): Uri? {
        val base = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        return try {
            context.contentResolver.query(
                base,
                arrayOf(MediaStore.Audio.Media._ID),
                "${MediaStore.MediaColumns.DATA}=?",
                arrayOf(path),
                null,
            )?.use { c ->
                if (c.moveToFirst()) {
                    Uri.withAppendedPath(base, c.getLong(0).toString())
                } else {
                    null
                }
            }
        } catch (e: Exception) {
            null
        }
    }

    private fun queryByNameAndSize(context: Context, name: String, size: Long): Uri? {
        val base = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        return try {
            context.contentResolver.query(
                base,
                arrayOf(MediaStore.Audio.Media._ID),
                "${MediaStore.MediaColumns.DISPLAY_NAME}=? AND ${MediaStore.MediaColumns.SIZE}=?",
                arrayOf(name, size.toString()),
                null,
            )?.use { c ->
                if (c.moveToFirst()) {
                    Uri.withAppendedPath(base, c.getLong(0).toString())
                } else {
                    null
                }
            }
        } catch (e: Exception) {
            null
        }
    }

    /** The SIZE the document provider reports for [docUri] (null when omitted). */
    private fun querySize(context: Context, docUri: Uri): Long? =
        try {
            context.contentResolver.query(docUri, null, null, null, null)?.use { c ->
                val idx = c.getColumnIndex(OpenableColumns.SIZE)
                if (idx >= 0 && c.moveToFirst()) c.getLong(idx) else null
            }
        } catch (e: Exception) {
            null
        }
}