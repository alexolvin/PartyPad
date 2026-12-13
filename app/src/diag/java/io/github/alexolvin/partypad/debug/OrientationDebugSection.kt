package io.github.alexolvin.partypad.debug

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import io.github.alexolvin.partypad.PartyPadApplication
import io.github.alexolvin.partypad.R
import io.github.alexolvin.partypad.config.ThemeTokens
import io.github.alexolvin.partypad.config.Tunables

/**
 * WP4 §1.2: the «Ориентация» section of Settings — four buttons inject a RAW
 * sensor azimuth (the value a physically rotated phone reports) into
 * [DebugOrientationSource], which runs the production [io.github.alexolvin.partypad.ui.main.OrientationSnap]
 * mapping; the current content angle is shown under the buttons. Debug and
 * preview builds only (UX8 §1: the preview build reproduces rotation defects
 * on-device); the shared diag source dir never merges into release (G6).
 */
@Composable
fun OrientationDebugSection() {
    val container = (LocalContext.current.applicationContext as PartyPadApplication).container
    val source = container.orientationSource
    val angle by source.angle.collectAsState(initial = 0)
    Column {
        Text(
            text = stringResource(R.string.debug_orientation_title),
            color = MaterialTheme.colorScheme.primary,
        )
        Spacer(Modifier.height(ThemeTokens.editorChipPadDp))
        Row(horizontalArrangement = Arrangement.spacedBy(ThemeTokens.editorChipPadDp)) {
            for (raw in Tunables.legalContentAngles) {
                Text(
                    text = raw.toString(),
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .testTag("orient_raw_$raw")
                        .clickable { (source as? DebugOrientationSource)?.injectRawAzimuth(raw) }
                        .padding(ThemeTokens.settingsButtonPaddingDp),
                )
            }
        }
        Spacer(Modifier.height(ThemeTokens.editorChipPadDp))
        Text(
            text = stringResource(R.string.debug_orientation_content, angle),
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.testTag("orient_content_angle"),
        )
    }
}