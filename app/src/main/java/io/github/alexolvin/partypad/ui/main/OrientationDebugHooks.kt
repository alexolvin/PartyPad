package io.github.alexolvin.partypad.ui.main

import android.content.Context
import androidx.compose.runtime.Composable

/**
 * Debug-only orientation hooks (WP4 §1.2). Both vars stay null in preview and
 * release — only `src/debug`'s DebugInitProvider installs them — so the
 * production sensor path and the settings UI are untouched there (gate G6).
 */
object OrientationSourceProvider {

    /** Creates the [OrientationSource]; a debug build swaps in an injectable one. */
    var factoryFor: ((Context) -> OrientationSource)? = null
}

object OrientationDebugUiProvider {

    /** The «Ориентация» settings section (four raw-azimuth buttons); null outside debug. */
    var section: (@Composable () -> Unit)? = null
}