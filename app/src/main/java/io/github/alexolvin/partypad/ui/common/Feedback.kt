package io.github.alexolvin.partypad.ui.common

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import io.github.alexolvin.partypad.BuildConfig
import io.github.alexolvin.partypad.R
import io.github.alexolvin.partypad.config.ThemeTokens
import io.github.alexolvin.partypad.config.Tunables
import io.github.alexolvin.partypad.ui.theme.LocalPalette

/**
 * DS4 §5: «Написать разработчику» — one `ACTION_SENDTO` `mailto:` intent with
 * the localized subject «PartyPad <версия> — отзыв» and the four-line body
 * template (app version, Android version, device model, language + empty space
 * for the text); no other data leaves the device. When no mail app resolves,
 * the address goes to the clipboard with «Адрес скопирован: …» instead. The
 * address lives in [Tunables.feedbackEmail] — the single constant (DS4 §5).
 */
object Feedback {

    /** The filled mailto intent, or null when no mail app resolves it. */
    fun intent(context: Context): Intent? {
        val locale = context.resources.configuration.locales[0]
        val body = context.getString(
            R.string.feedback_body,
            BuildConfig.VERSION_NAME,
            Build.VERSION.RELEASE,
            Build.MODEL,
            locale.displayLanguage.ifBlank { locale.toLanguageTag() },
        )
        val mail = Intent(
            Intent.ACTION_SENDTO,
            Uri.parse("mailto:" + Tunables.feedbackEmail),
        )
            .putExtra(
                Intent.EXTRA_SUBJECT,
                context.getString(R.string.feedback_subject, BuildConfig.VERSION_NAME),
            )
            .putExtra(Intent.EXTRA_TEXT, body)
        return if (mail.resolveActivity(context.packageManager) != null) mail else null
    }

    /** The clipboard fallback of [intent] (DS4 §5: «адрес копируется в буфер»). */
    fun copyEmail(context: Context) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("email", Tunables.feedbackEmail))
    }
}

/** The shared click action of both feedback links (settings row + editor). */
fun feedbackClick(context: Context) {
    val mail = Feedback.intent(context)
    if (mail != null) {
        context.startActivity(mail)
    } else {
        Feedback.copyEmail(context)
        Toast.makeText(
            context,
            context.getString(R.string.settings_feedback_copied, Tunables.feedbackEmail),
            Toast.LENGTH_SHORT,
        ).show()
    }
}

/**
 * DS4 §5.2: the small accent-coloured text link at the bottom of the tile
 * editor («Сообщить об ошибке или предложить улучшение») — the second of the
 * two feedback locations, the settings row being the first (§3).
 */
@Composable
fun FeedbackLink() {
    val context = LocalContext.current
    Text(
        text = stringResource(R.string.editor_feedback_link),
        color = LocalPalette.current.accent,
        style = MaterialTheme.typography.bodySmall,
        textAlign = TextAlign.Center,
        modifier = Modifier
            .fillMaxWidth()
            .clickable { feedbackClick(context) }
            .padding(ThemeTokens.settingsButtonPaddingDp),
    )
}