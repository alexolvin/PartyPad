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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import io.github.alexolvin.partypad.PartyPadApplication
import io.github.alexolvin.partypad.R
import io.github.alexolvin.partypad.config.ThemeTokens
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * UX8 §1: the «Демо-состояние» section of Settings — two buttons re-seed the
 * ten demo tiles through [DebugDemoSeed.seed]: with photos (the default mockup
 * state) and without photos (the placeholder rotation captures). Debug and
 * preview builds only (the shared diag source dir never merges into release,
 * gate G6); the seed runs off the main thread because [DebugDemoSeed.seed]
 * blocks on the store rewrite.
 */
@Composable
fun DemoSeedSection() {
    val context = LocalContext.current.applicationContext
    val container = (context as PartyPadApplication).container
    val scope = rememberCoroutineScope()
    Column {
        Text(
            text = stringResource(R.string.debug_demo_seed_title),
            color = MaterialTheme.colorScheme.primary,
        )
        Spacer(Modifier.height(ThemeTokens.editorChipPadDp))
        Row(horizontalArrangement = Arrangement.spacedBy(ThemeTokens.editorChipPadDp)) {
            Text(
                text = stringResource(R.string.debug_demo_seed_with_photos),
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .testTag("demo_seed_with_photos")
                    .clickable {
                        scope.launch(Dispatchers.IO) {
                            DebugDemoSeed.seed(container, context, withPhotos = true)
                        }
                    }
                    .padding(ThemeTokens.settingsButtonPaddingDp),
            )
            Text(
                text = stringResource(R.string.debug_demo_seed_no_photos),
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .testTag("demo_seed_no_photos")
                    .clickable {
                        scope.launch(Dispatchers.IO) {
                            DebugDemoSeed.seed(container, context, withPhotos = false)
                        }
                    }
                    .padding(ThemeTokens.settingsButtonPaddingDp),
            )
        }
    }
}