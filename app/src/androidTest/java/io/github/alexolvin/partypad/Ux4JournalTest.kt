package io.github.alexolvin.partypad

import android.net.Uri
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.alexolvin.partypad.diag.DiagnosticsSection
import io.github.alexolvin.partypad.diag.DiagnosticsShare
import org.json.JSONObject
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * T-UX4-7 (UX4 §3.1, §5): the «Диагностика» journal. The settings entry is wired
 * in the debug/preview variants only (the diag source dir; release is covered by
 * gate G6), the shared file is formed under `cache/diag/`, and — the acceptance
 * criterion — it carries no `content://` token and no file name even when the
 * seeded events contain both (the [Diagnostics] sanitisation redacts every
 * scheme-prefixed token; the bind line keeps only the extension).
 */
@RunWith(AndroidJUnit4::class)
class Ux4JournalTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val ctx: TestApp get() = ApplicationProvider.getApplicationContext()

    @Test
    fun settingsEntryExistsAndRendersShareItem() {
        // The debug/preview init providers install the section; release leaves it
        // null (gate G6). A non-null hook is the runtime proof the item exists.
        assertNotNull("DiagnosticsUiProvider.section must be installed (debug/preview)", DiagnosticsUiProvider.section)
        composeRule.setContent { DiagnosticsSection() }
        val shareLabel = ctx.getString(R.string.settings_diag_share)
        composeRule.onNodeWithText(shareLabel).assertIsDisplayed()
        val diagHeader = ctx.getString(R.string.settings_diag)
        composeRule.onNodeWithText(diagHeader).assertIsDisplayed()
    }

    @Test
    fun journalFileIsFormedAndCarriesNoUriOrFileName() {
        // Seed adversarial events the way the real FLAC/WAV/OPUS paths log them:
        // a bind line (authority + extension only) and a player error whose
        // message carries the full SAF URI plus a file name.
        Diagnostics.log(
            "audio bind mime=audio/opus size=4812345 ext=opus",
            Uri.parse("content://media/external/audio/1001"),
        )
        Diagnostics.log(
            "player error",
            Uri.parse("content://media/external/audio/1002"),
            IllegalStateException("decode failed"),
            "MediaExtractor failed for content://media/external/audio/White_Roses.opus",
        )

        val file = DiagnosticsShare.writeFile(ctx)
        assertNotNull("journal file must be formed", file)
        val f = file as File
        assertTrue("journal file must exist on disk", f.exists())
        val content = f.readText()

        val diag = JSONObject()
            .put("path", f.absolutePath)
            .put("bytes", f.length())

        // Header is present.
        assertTrue("header line", content.contains("PartyPad diagnostics log"))
        assertTrue("version line", content.contains("version="))
        assertTrue("generated line", content.contains("generated="))
        assertTrue("session-events marker", content.contains("session events"))

        // Safe fields that SHOULD be there: authority + the sanitisation marker
        // (WP4 §3: `<uri>`) + the exception message, which IS the symptom.
        assertTrue("authority is logged", content.contains("authority=media"))
        assertTrue("scheme token is redacted to <uri>", content.contains("<uri>"))
        assertTrue("exception message is logged", content.contains("msg=decode failed"))
        assertTrue("exception class is logged", content.contains("ex=java.lang.IllegalStateException"))

        // The acceptance criterion: no content:// and no file name (grep = 0).
        val contentUriCount = content.split("content://").size - 1
        val fileNameCount = content.split("White_Roses").size - 1
        diag.put("content_uri_occurrences", contentUriCount)
            .put("file_name_occurrences", fileNameCount)
        File(ctx.filesDir, "ux4shots").mkdirs()
        File(ctx.filesDir, "ux4_journal_result.json").writeText(diag.toString(2))
        assertTrue("journal must not contain content:// (found $contentUriCount)", contentUriCount == 0)
        assertTrue("journal must not contain a file name (found $fileNameCount)", fileNameCount == 0)
    }

    @Test
    fun crashBlockReachesJournalAndShareFile() {
        // WP5 §1.1 / T-UX6-4 (instrumented part): the crash block the installed
        // uncaught handler writes when the debug crash button throws must carry
        // class, sanitised message, stack and cause chain and be on disk before
        // the process dies; «Поделиться журналом» then carries the stack plus
        // the session events. The restart-survival half (crash button →
        // relaunch → share file carries the previous session) is the owner's
        // device script — an instrumentation process cannot crash itself.
        val err = IllegalStateException(
            "journal crash test",
            RuntimeException("cause survives too"),
        )
        Journal.appendCrash(Thread.currentThread(), err)

        val f = Journal.journalFile(ctx)
        assertNotNull("journal file must exist (init provider installs it)", f)
        val content = checkNotNull(f).readText()
        assertTrue("crash block header", content.contains("--- uncaught on"))
        assertTrue(
            "crash class + message",
            content.contains("ex=java.lang.IllegalStateException msg=journal crash test"),
        )
        assertTrue("crash stack line", content.contains("at io.github.alexolvin.partypad"))
        assertTrue("cause chain", content.contains("caused by java.lang.RuntimeException"))

        val share = DiagnosticsShare.writeFile(ctx)
        assertNotNull("share file must be formed", share)
        val shareFile = share as File
        val shared = shareFile.readText()
        assertTrue("share carries the crash block", shared.contains("--- uncaught on"))
        assertTrue(
            "share carries the crash stack",
            shared.contains("ex=java.lang.IllegalStateException msg=journal crash test"),
        )
        assertTrue("share carries session events", shared.contains("--- session start"))

        val diag = JSONObject()
            .put("journal_path", f.absolutePath)
            .put("share_path", shareFile.absolutePath)
            .put("crash_blocks", content.split("--- uncaught on").size - 1)
        File(ctx.filesDir, "ux4shots").mkdirs()
        File(ctx.filesDir, "ux6_journal_crash_result.json").writeText(diag.toString(2))
    }
}