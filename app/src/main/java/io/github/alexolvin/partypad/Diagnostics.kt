package io.github.alexolvin.partypad

import android.net.Uri
import android.util.Log
import io.github.alexolvin.partypad.media.SafUris

/**
 * UX2 §2.1: the release/preview diagnostic line (tag `PartyPad`) the owner's
 * `Get-PartyPadLog.ps1` collects. Only safe fields go out: the message, the
 * provider authority and the exception class + message — never the full URI,
 * the file name or the path (WP4 §3: [sanitize]). UX4 §3.1: [detail] carries an exception message (player
 * errors are part of the shared journal) and is URI-sanitized before it joins
 * the line; every line also enters [Journal] (WP5 §1.1: the file journal).
 */
object Diagnostics {
    const val TAG = "PartyPad"

    /**
     * Test seam (UX2 §2.4): when set, the line is handed here instead of
     * `Log.w`, so the grant-denied branches are asserted without a logcat
     * capture. Always null in production.
     */
    internal var sink: ((String) -> Unit)? = null

    fun log(message: String, uri: Uri? = null, err: Throwable? = null, detail: String? = null) {
        val sb = StringBuilder(message)
        if (uri != null) sb.append(" authority=").append(uri.authority ?: "?")
        if (err != null) {
            sb.append(" ex=").append(err.javaClass.name)
            // WP4 §3: the exception message IS the symptom (`setDataSource
            // failed: status=…`, the SecurityException text) — sanitized below.
            err.message?.let { sb.append(" msg=").append(sanitize(it)) }
        }
        if (detail != null) sb.append(" msg=").append(sanitize(detail))
        val line = sb.toString()
        Journal.append(line)
        val s = sink
        if (s != null) s(line) else Log.w(TAG, line)
    }

    /**
     * WP5 §1.1: every access-dialog decision — shown or skipped — journaled
     * with its reason: the operation, the decision, the exception class (when
     * the dialog came from a [SecurityException]) and the volume class. One
     * call site per decision, so the owner's log shows WHY a dialog appeared
     * (or why it did not).
     */
    fun accessDialogDecision(op: String, shown: Boolean, uri: Uri?, ex: Throwable? = null) {
        val sb = StringBuilder("access dialog op=").append(op)
            .append(" shown=").append(shown)
            .append(" volume=").append(uri?.let { SafUris.volumeClassOf(it) } ?: "?")
        if (ex != null) sb.append(" ex=").append(ex.javaClass.name)
        val line = sb.toString()
        Journal.append(line)
        val s = sink
        if (s != null) s(line) else Log.w(TAG, line)
    }

    /**
     * UX4 §3.1 / WP4 §3: the shared journal must never carry a URI or a file
     * name, so every scheme-prefixed token (content://, file://, http…) becomes
     * `<uri>`, and — since exception messages quote bare POSIX paths too — every
     * absolute multi-segment path becomes `<path>`. MIME types (`audio/mpeg`)
     * are untouched: their slash is preceded by a word character.
     */
    internal fun sanitize(text: String): String =
        PATH_TOKEN_RE.replace(URI_TOKEN_RE.replace(text, "<uri>"), "<path>")

    private val URI_TOKEN_RE = Regex("[A-Za-z][A-Za-z0-9+.-]*://\\S*")
    private val PATH_TOKEN_RE = Regex("(?<![A-Za-z0-9+_-])/[A-Za-z0-9_.%-]+(?:/[A-Za-z0-9_.%-]+)+")
}