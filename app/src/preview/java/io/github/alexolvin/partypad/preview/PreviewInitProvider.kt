package io.github.alexolvin.partypad.preview

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import io.github.alexolvin.partypad.DiagnosticsUiProvider
import io.github.alexolvin.partypad.Journal
import io.github.alexolvin.partypad.diag.DiagnosticsShare

/**
 * A no-op [ContentProvider] that runs once per process in the PREVIEW build
 * (UX4 §3.1 / DS4 §3): the system instantiates it at app startup and it
 * installs the «Диагностика» settings rows ([DiagnosticsShare] journal share +
 * the journal crash test, diag source dir). The release build merges neither
 * this provider nor the diag classes (gate G6), so [DiagnosticsUiProvider]
 * stays null there and the rows are absent.
 */
class PreviewInitProvider : ContentProvider() {

    override fun onCreate(): Boolean {
        val appContext = context ?: return true
        // WP5 §1.1: the crash-surviving file journal; preview only (gate G6).
        Journal.install(appContext)
        DiagnosticsUiProvider.onShare = { DiagnosticsShare.share(appContext) }
        DiagnosticsUiProvider.onCrash = { throw IllegalStateException("journal crash test") }
        return true
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor? = null

    override fun getType(uri: Uri): String? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?,
    ): Int = 0
}