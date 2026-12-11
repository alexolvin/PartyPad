package io.github.alexolvin.partypad

import androidx.compose.runtime.Composable

/**
 * UX4 §3.1: the «Диагностика» settings section exists only in the debug and
 * preview variants — their startup providers ([DebugInitProvider] and the
 * preview init provider) install [section]; the release build never references
 * the diag classes (gate G6), so the hook stays null there and the entry is
 * absent. One concern, one mechanism — the same pattern as
 * [io.github.alexolvin.partypad.audio.PlaybackEventObserverProvider].
 */
object DiagnosticsUiProvider {
    @Volatile
    var section: (@Composable () -> Unit)? = null
}