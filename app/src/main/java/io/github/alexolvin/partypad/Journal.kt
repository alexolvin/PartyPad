package io.github.alexolvin.partypad

import android.content.Context
import android.os.Process
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * WP5 §1.1: the diagnostic journal that survives the process. Every
 * [Diagnostics] line is appended to a file ring of [capacity] lines in
 * `filesDir` (rotated by rewriting the retained window), each process start
 * carries a `--- session start … ---` marker with a UTC timestamp, and an
 * uncaught-exception handler writes the crash block (class, message, stack —
 * URI-sanitised) before chaining to the previous handler. «Поделиться
 * журналом» ([io.github.alexolvin.partypad.diag.DiagnosticsShare]) sends the
 * whole file, so the current AND the previous sessions reach the owner.
 *
 * The journal is only OPENED by [install], which the debug and preview init
 * providers call (gate G6: release never installs it and never writes the
 * file); an uninstalled journal drops [append] lines silently — the logcat
 * line [Diagnostics] writes stays the release-side channel.
 */
object Journal {
    const val capacity = 2000

    /** Rotation threshold: compact (rewrite the retained window) past this. */
    private const val rotateAt = capacity + capacity / 2

    const val fileName = "journal.log"

    private var file: File? = null
    private var fileLines = 0
    private val lines = ArrayDeque<String>(capacity)

    /**
     * Open the journal file, append the session-start marker and install the
     * crash handler. Once per process; later calls are no-ops.
     */
    @Synchronized
    fun install(context: Context) {
        if (file != null) return
        val f = File(context.filesDir, fileName)
        file = f
        try {
            val existing = if (f.isFile) f.readLines() else emptyList()
            fileLines = existing.size
            lines.clear()
            lines.addAll(existing.takeLast(capacity))
            appendLocked("--- session start ${utcNow()} pid=${Process.myPid()} ---")
        } catch (e: Exception) {
            Diagnostics.log("journal install failed ex=${e.javaClass.simpleName}")
        }
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, err ->
            appendCrash(thread, err)
            previous?.uncaughtException(thread, err)
        }
    }

    /** Append one journal line; a no-op before [install] (release). */
    fun append(line: String) = synchronized(this) { appendLocked(line) }

    /**
     * The crash block: thread name, exception class, sanitised message and the
     * full stack, then a flush — the block must be on disk before the process
     * dies. Chaining to the previous handler is the caller's job only for the
     * installed handler; [appendCrash] itself never rethrows.
     */
    @Synchronized
    fun appendCrash(thread: Thread, err: Throwable) {
        if (file == null) return
        val block = StringBuilder()
        block.append("--- uncaught on ").append(thread.name).append(" ---\n")
        block.append("ex=").append(err.javaClass.name)
        err.message?.let { block.append(" msg=").append(Diagnostics.sanitize(it)) }
        block.append('\n')
        for (element in err.stackTrace) {
            block.append("  at ").append(Diagnostics.sanitize(element.toString())).append('\n')
        }
        var cause = err.cause
        var depth = 0
        while (cause != null && depth < 5) {
            block.append("caused by ").append(cause.javaClass.name)
            cause.message?.let { block.append(" msg=").append(Diagnostics.sanitize(it)) }
            block.append('\n')
            cause = cause.cause
            depth++
        }
        for (line in block.toString().trimEnd('\n').split('\n')) appendLocked(line)
        try {
            // Process death keeps the page cache; the sync guards the crash
            // block against a kernel-side loss before the process goes.
            FileOutputStream(file, true).use { it.fd.sync() }
        } catch (e: Exception) {
            // The journal is best-effort; the chain to the previous handler
            // continues regardless (the caller's handler call is outside).
        }
    }

    /** The journal file, or null when the journal was never installed. */
    fun journalFile(context: Context): File? =
        File(context.filesDir, fileName).takeIf { it.isFile }

    private fun appendLocked(line: String) {
        val f = file ?: return
        try {
            FileOutputStream(f, true).use { it.write((line + "\n").toByteArray()) }
            fileLines++
            lines.addLast(line)
            while (lines.size > capacity) lines.removeFirst()
            if (fileLines > rotateAt) {
                f.writeText(lines.joinToString("\n") { it + "\n" })
                fileLines = lines.size
            }
        } catch (e: Exception) {
            // A broken journal must not take the app down with it.
        }
    }

    private fun readLastLines(f: File, count: Int): List<String> =
        f.readLines().takeLast(count)

    private fun utcNow(): String =
        SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
            .apply { timeZone = TimeZone.getTimeZone("UTC") }
            .format(Date())
}