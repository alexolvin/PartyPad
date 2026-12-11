package io.github.alexolvin.partypad

import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.alexolvin.partypad.config.Tunables
import io.github.alexolvin.partypad.ui.common.Feedback
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * DS4 §5.4: the «Написать разработчику» intent is assembled correctly —
 * ACTION_SENDTO `mailto:<feedbackEmail>`, the localized subject carrying the
 * app version and the four-line body template (app version, Android release,
 * device model, language) with the empty tail; no other data. When no mail
 * app resolves the intent, [Feedback.copyEmail] puts the address on the
 * clipboard instead — both branches are asserted (the device decides which
 * one the intent takes).
 */
@RunWith(AndroidJUnit4::class)
class FeedbackIntentTest {

    // Android 10+ only lets the *focused* app read the clipboard, so the
    // activity must be on screen for the fallback branch to be observable.
    @get:Rule
    val rule: AndroidComposeTestRule<*, MainActivity> = createAndroidComposeRule<MainActivity>()

    private val ctx: Context get() = ApplicationProvider.getApplicationContext()

    @Test
    fun intentCarriesMailtoSubjectAndFourLineBody() {
        val mail = Feedback.intent(ctx)
        if (mail == null) {
            // No mail app resolves mailto: on this device — the clipboard
            // fallback below is the branch under test here.
            return
        }
        assertEquals(Intent.ACTION_SENDTO, mail.action)
        assertEquals("mailto", mail.data?.scheme)
        // A `mailto:` URI carries the address in schemeSpecificPart, not host.
        assertEquals(Tunables.feedbackEmail, mail.data?.schemeSpecificPart)
        val subject = mail.getStringExtra(Intent.EXTRA_SUBJECT)
        assertNotNull("subject present", subject)
        assertTrue("subject carries the version: $subject",
            subject!!.contains(BuildConfig.VERSION_NAME))
        val body = mail.getStringExtra(Intent.EXTRA_TEXT)
        assertNotNull("body present", body)
        // The template is four lines + the empty tail it ends with.
        val lines = body!!.split("\n")
        assertTrue("body has the four template lines: $lines", lines.size >= 5)
        assertEquals(BuildConfig.VERSION_NAME, lines[0].substringAfterLast(": ").trim())
        assertEquals(Build.VERSION.RELEASE, lines[1].substringAfterLast(": ").trim())
        assertEquals(Build.MODEL, lines[2].substringAfterLast(": ").trim())
        assertTrue("the language line is filled: ${lines[3]}", lines[3].isNotBlank())
        assertEquals("the template ends with the empty tail", "", lines[4])
        // Nothing else leaves the device: no extra data beyond subject + body.
        assertEquals(2, mail.extras?.keySet()?.size)
    }

    @Test
    fun clipboardFallbackCarriesTheAddress() {
        // The rule keeps MainActivity resumed; a focused window is what the
        // platform requires before this app may read back its own clip.
        rule.waitForIdle()
        Feedback.copyEmail(ctx)
        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip = cm.primaryClip
        assertNotNull("clipboard clip present", clip)
        assertEquals(1, clip!!.itemCount)
        assertEquals(Tunables.feedbackEmail,
            clip.getItemAt(0).coerceToText(ctx).toString())
    }
}