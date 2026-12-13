package io.github.alexolvin.partypad.ui.main

import androidx.compose.runtime.Composable

/**
 * UX8 §1: the «Демо-состояние» settings section hook — the debug and preview
 * init providers install the diag [DemoSeedSection] composable (re-seed the
 * ten demo tiles with or without photos, so the rotation captures can cover
 * both states); release keeps the hook null (gate G6) and the section is
 * absent. Same pattern as [OrientationDebugUiProvider].
 */
object DemoSeedUiProvider {

    /** The demo-seed settings section; null outside debug/preview. */
    @Volatile
    var section: (@Composable () -> Unit)? = null
}