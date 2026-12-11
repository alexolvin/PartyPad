package io.github.alexolvin.partypad.domain

/**
 * WP4 §3.2/§3.4: pure string math over SAF document ids of the external
 * storage provider (`primary:Music/x.mp3`, `1234-5678:Music/x.mp3`). The
 * volume prefix decides [volumeClass] (primary vs the removable card, without
 * the path itself); [folderDocId] and [contains] drive the «Разрешить» tree
 * flow (the folder of the file and the «tree contains the file» check).
 *
 * Pure Kotlin — no android.* (gate G11).
 */
object DocIds {

    /** `primary` or `non-primary` from the document-id volume prefix (no path). */
    fun volumeClass(docId: String): String =
        if (docId.substringBefore(':', missingDelimiterValue = docId) == "primary") "primary" else "non-primary"

    /**
     * The folder document-id of [docId]: the path minus its last segment, or —
     * for a file at the volume root (`primary:x.mp3`) — the volume root itself
     * (`primary:`).
     */
    fun folderDocId(docId: String): String {
        val slash = docId.lastIndexOf('/')
        if (slash >= 0) return docId.substring(0, slash)
        val colon = docId.lastIndexOf(':')
        return if (colon >= 0) docId.substring(0, colon) + ":" else docId
    }

    /**
     * True when [fileDocId] lives inside the tree [treeDocId] (the tree root —
     * an id ending in `:` — covers the whole volume). A same-prefix-but-different
     * folder (`Music2` under `Music`) must NOT match.
     */
    fun contains(fileDocId: String, treeDocId: String): Boolean {
        if (fileDocId == treeDocId) return true
        if (treeDocId.endsWith(":")) return fileDocId.startsWith(treeDocId)
        return fileDocId.startsWith("$treeDocId/") || fileDocId.startsWith("$treeDocId:")
    }
}