package io.github.alexolvin.partypad

/**
 * UX4 §3.1 / DS4 §3: the «Диагностика» rows of the settings screen exist only
 * in the debug and preview variants — their startup providers ([DebugInitProvider]
 * and the preview init provider) install [onShare] (journal share) and [onCrash]
 * (the journal crash test); the release build never references the diag classes
 * (gate G6), so the hooks stay null there and the rows are absent. One concern,
 * one mechanism — the same pattern as
 * [io.github.alexolvin.partypad.audio.PlaybackEventObserverProvider].
 */
object DiagnosticsUiProvider {
    @Volatile
    var onShare: (() -> Unit)? = null

    @Volatile
    var onCrash: (() -> Unit)? = null
}