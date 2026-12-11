package io.github.alexolvin.partypad.diag

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import io.github.alexolvin.partypad.R
import io.github.alexolvin.partypad.config.ThemeTokens

/**
 * UX4 §3.1: the «Диагностика» section of Settings — «Поделиться журналом»
 * writes the last [io.github.alexolvin.partypad.SessionLog] lines to a cache
 * file and fires ACTION_SEND ([DiagnosticsShare]). This file lives in the
 * shared diag source dir, merged into the debug and preview variants only;
 * the release build never references it (gate G6), so the entry is absent
 * there. All numbers come from [ThemeTokens] (gate G1).
 */
@Composable
fun DiagnosticsSection() {
    val context = LocalContext.current
    Column {
        Text(
            text = stringResource(R.string.settings_diag),
            color = MaterialTheme.colorScheme.primary,
        )
        Spacer(Modifier.height(ThemeTokens.editorChipPadDp))
        Text(
            text = stringResource(R.string.settings_diag_share),
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier
                .clickable { DiagnosticsShare.share(context) }
                .padding(ThemeTokens.settingsButtonPaddingDp),
        )
        // WP5 §1.1 / T-UX6-4: an uncaught throw on the main thread — the crash
        // block must reach the journal file before the process dies.
        Text(
            text = stringResource(R.string.settings_diag_crash),
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier
                .clickable { throw IllegalStateException("journal crash test") }
                .padding(ThemeTokens.settingsButtonPaddingDp),
        )
    }
}