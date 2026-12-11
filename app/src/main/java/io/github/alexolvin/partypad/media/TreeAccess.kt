package io.github.alexolvin.partypad.media

import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import io.github.alexolvin.partypad.Diagnostics
import io.github.alexolvin.partypad.data.SettingsDataStore
import io.github.alexolvin.partypad.domain.DocIds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/**
 * WP4 §3.4: the owner's tree flow, shared by the editor (bind) and the grid
 * (playback availability). «Разрешить» opens `ACTION_OPEN_DOCUMENT_TREE` at the
 * file's folder; the granted tree is taken (persistable) and memorized, so the
 * next files of that folder and its subfolders bind without a new prompt; the
 * tile stores the document URI built FROM THE TREE.
 */
class TreeAccess(
    private val importer: AudioImporter,
    private val settings: SettingsDataStore,
) {

    /** A memorized tree covering [fileUri], or null (silent rebind path). */
    suspend fun memorizedTreeFor(fileUri: Uri): Uri? {
        val docId = SafUris.treeDocIdOf(fileUri) ?: return null
        val tree = settings.audioTreeGrants.first().firstOrNull { candidate ->
            // treeDocIdOf (not docIdOf): the tree flow covers whatever provider
            // answered the picker, not only the external-storage one (WP4 §3.4).
            val treeDocId = SafUris.treeDocIdOf(Uri.parse(candidate))
            treeDocId != null && DocIds.contains(docId, treeDocId)
        } ?: return null
        return Uri.parse(tree)
    }

    /** The file's folder URI for `EXTRA_INITIAL_URI` of the tree picker. */
    fun initialUriFor(fileUri: Uri): Uri? {
        val docId = SafUris.treeDocIdOf(fileUri) ?: return null
        val folder = DocIds.folderDocId(docId)
        return Uri.parse("content://${fileUri.authority}/document/${Uri.encode(folder)}")
    }

    /** The tree-picker intent for [fileUri]'s folder (initial URI when known). */
    fun treePickerIntent(fileUri: Uri): Intent =
        Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
            initialUriFor(fileUri)?.let { putExtra(DocumentsContract.EXTRA_INITIAL_URI, it) }
        }

    /** Take the tree grant (READ) and memorize it; false on a throw. The
     *  persistable flag belongs to the request side — `takePersistableUriPermission`
     *  takes only the grant flags themselves (lint WrongConstant). */
    suspend fun grantTree(treeUri: Uri): Boolean = withContext(Dispatchers.IO) {
        try {
            // Through the importer seam: the same resolver the document takes use.
            importer.takePersistable(treeUri)
            settings.addTreeGrant(treeUri.toString())
            Diagnostics.log(
                "tree grant taken persisted=true volume=${SafUris.volumeClassOf(treeUri)}",
                treeUri,
            )
            true
        } catch (e: SecurityException) {
            Diagnostics.log("tree grant take failed", treeUri, e)
            false
        }
    }

    /**
     * The document URI built from [treeUri] for [fileUri]
     * (`DocumentsContract.buildDocumentUriUsingTree`), or null when the folder
     * does not contain the file (§3.4: the tile stays without a track).
     */
    fun documentUriFor(treeUri: Uri, fileUri: Uri): Uri? {
        val fileDocId = SafUris.treeDocIdOf(fileUri) ?: return null
        val treeDocId = SafUris.treeDocIdOf(treeUri) ?: return null
        if (!DocIds.contains(fileDocId, treeDocId)) return null
        return runCatching {
            DocumentsContract.buildDocumentUriUsingTree(treeUri, fileDocId)
        }.getOrNull()
    }

    /** Bind through [treeUri]; null when the folder does not contain the file. */
    suspend fun bindViaTree(fileUri: Uri, treeUri: Uri): AudioBind? = withContext(Dispatchers.IO) {
        val built = documentUriFor(treeUri, fileUri) ?: return@withContext null
        importer.bindViaTree(built)
    }
}