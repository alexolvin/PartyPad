package io.github.alexolvin.partypad.media

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import io.github.alexolvin.partypad.domain.DocIds

/**
 * WP4 §3.2/§3.4: the URI-side helpers of the SAF journal and tree flow — the
 * document id of an external-storage document and its volume class
 * (`primary` / `non-primary`, by the document-id prefix, never the path).
 */
object SafUris {

    const val DOCUMENTS_AUTHORITY = "com.android.externalstorage.documents"

    /** The document id of [uri] for the external-storage provider, else null. */
    fun docIdOf(uri: Uri): String? =
        if (uri.authority == DOCUMENTS_AUTHORITY) {
            runCatching { DocumentsContract.getDocumentId(uri) }.getOrNull()
        } else {
            null
        }

    /**
     * The document id of any `/document/…` or `/tree/…` URI (the tree flow of
     * WP4 §3.4 works for whatever provider answered the picker, not only the
     * external-storage one).
     */
    fun treeDocIdOf(uri: Uri): String? {
        val segments = uri.pathSegments
        return when (segments.firstOrNull()) {
            "document" -> DocumentsContract.getDocumentId(uri).ifEmpty { null }
            // A tree URI is /tree/<treeId>; getDocumentId parses only /document/
            // URIs (it throws for those), so the tree id comes straight from the
            // second segment — without it the whole WP4 §3.4 tree flow is dead.
            "tree" -> segments.getOrNull(1)?.ifEmpty { null }
            else -> null
        }
    }

    /**
     * The journal volume class of [uri]: `primary` / `non-primary` for external
     * storage (document-id prefix), `primary` / `non-primary` for a `file`
     * path under `/storage/emulated`, `other` for anything else.
     */
    fun volumeClassOf(uri: Uri): String =
        docIdOf(uri)?.let { DocIds.volumeClass(it) }
            ?: if (uri.scheme == "file") {
                if (uri.path?.startsWith("/storage/emulated") == true) "primary" else "non-primary"
            } else {
                "other"
            }

    /**
     * Whether [uri] points at the device's internal (primary) volume — the
     * dialog text names the volume the owner picked from (S20+ finding: the
     * same denial happens on both volumes). Covers external-storage document
     * URIs (doc-id prefix), `file` URIs under `/storage/emulated`, and MediaStore
     * URIs (`content://media/external_primary/...`).
     */
    fun isInternalVolume(uri: Uri): Boolean =
        docIdOf(uri)?.let { DocIds.volumeClass(it) == "primary" }
            ?: if (uri.scheme == "file") {
                uri.path?.startsWith("/storage/emulated") == true
            } else {
                uri.pathSegments.getOrNull(1) == "external_primary"
            }

    /** Whether [uri] carries a persisted READ grant right now. */
    fun hasPersistedRead(resolver: ContentResolver, uri: Uri): Boolean =
        resolver.persistedUriPermissions.any { it.uri == uri && it.isReadPermission }

    /**
     * UX11 §4: the filesystem path behind [uri], or null when the URI carries
     * none — a `file` path as-is, a Downloads `raw:<path>` document id, an
     * external-storage `primary:<rel>` id, or a secondary-volume
     * `<volume>:<rel>` id: the document-id prefix of a non-primary volume is
     * the volume id, and its mount point is `/storage/<volume-id>/` (the SD
     * card on the owner's S20+ is `2DD4-1907:` → `/storage/2DD4-1907/…`).
     * REL3 (2026-12-17): without this an SD document had no path and tiers
     * 2–4 of the import open chain never ran on the S20+. The chain uses it
     * when the picked provider denies the open.
     */
    fun rawPathOf(uri: Uri): String? {
        if (uri.scheme == "file") return uri.path
        val docId = treeDocIdOf(uri) ?: return null
        val m = Regex("^([^:/]+):(.+)$").matchEntire(docId)
        return when {
            docId.startsWith("raw:") -> docId.removePrefix("raw:")
            docId.startsWith("primary:") -> "/storage/emulated/0/" + docId.removePrefix("primary:")
            m != null -> {
                val (volume, rel) = m.destructured
                "/storage/$volume/$rel"
            }
            else -> null
        }
    }

    /**
     * UX11 §4: the external-storage document id of a filesystem [path] —
     * `/storage/emulated/0/<rel>` becomes `primary:<rel>`, any
     * `/storage/<volume>/<rel>` becomes `<volume>:<rel>`. On the primary
     * volume that provider opens the file directly (no MediaStore hop), so a
     * document some other provider denied by delegating to MediaStore can
     * still be opened through this one — the import fallback chain uses it
     * when the direct POSIX open is denied by scoped storage.
     */
    fun storageDocIdOf(path: String): String? {
        // The primary volume's mount point is /storage/emulated/0 — the 0 is
        // the user id, not a path segment, so the volume prefix is three
        // levels deep there and two elsewhere.
        if (path.startsWith("/storage/emulated/0/")) {
            val rel = path.removePrefix("/storage/emulated/0/")
            return if (rel.isEmpty()) null else "primary:$rel"
        }
        val m = Regex("^/storage/([^/]+)/(.+)$").matchEntire(path) ?: return null
        val (volume, rel) = m.destructured
        return "$volume:$rel"
    }
}