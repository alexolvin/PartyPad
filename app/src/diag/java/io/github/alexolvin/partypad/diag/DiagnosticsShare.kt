package io.github.alexolvin.partypad.diag

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import io.github.alexolvin.partypad.BuildConfig
import io.github.alexolvin.partypad.Journal
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * UX4 §3.1 / WP5 §1.1: «Поделиться журналом» — the WHOLE file journal
 * ([Journal]: current AND previous sessions, session markers, crash blocks)
 * becomes a text file under `cache/diag/` (exposed by the FileProvider `diag`
 * path) and is sent through ACTION_SEND. The content carries safe fields only
 * (the [io.github.alexolvin.partypad.Diagnostics] discipline: authority, MIME,
 * extension, sizes, durations, error classes) — never a URI or a file name.
 */
object DiagnosticsShare {
    private const val FILE_NAME = "partypad-diagnostics.txt"

    /**
     * Builds the share file (header + the whole journal file) and writes it to
     * `cache/diag/`. Returns the file, or null when the cache write fails. Split
     * out of [share] so the sanitised content can be asserted on its own
     * (T-UX4-7 greps the file) without firing the share sheet.
     */
    fun writeFile(context: Context): File? {
        val dir = File(context.cacheDir, "diag")
        if (!dir.isDirectory && !dir.mkdirs()) return null
        val file = File(dir, FILE_NAME)
        val sb = StringBuilder()
        sb.append("PartyPad diagnostics log\n")
        sb.append("version=").append(BuildConfig.VERSION_NAME).append('\n')
        sb.append("generated=").append(timestamp()).append('\n')
        sb.append("--- session events (all sessions, file journal) ---\n")
        val journal = Journal.journalFile(context)
        if (journal != null) sb.append(journal.readText())
        return try {
            file.writeText(sb.toString())
            file
        } catch (e: Exception) {
            null
        }
    }

    /** Writes the journal and fires the share sheet; false when the cache write fails. */
    fun share(context: Context): Boolean {
        val file = writeFile(context) ?: return false
        return try {
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, "PartyPad diagnostics ${timestamp()}")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(Intent.createChooser(send, FILE_NAME))
            true
        } catch (e: Exception) {
            false
        }
    }

    private fun timestamp(): String =
        SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
}