package io.github.alexolvin.partypad.debug

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import io.github.alexolvin.partypad.DiagnosticsUiProvider
import io.github.alexolvin.partypad.Journal
import io.github.alexolvin.partypad.audio.PlaybackEngine
import io.github.alexolvin.partypad.audio.PlaybackEventObserverProvider
import io.github.alexolvin.partypad.audio.RenderersFactoryProvider
import io.github.alexolvin.partypad.diag.DiagnosticsShare
import io.github.alexolvin.partypad.ui.main.DemoSeedUiProvider
import io.github.alexolvin.partypad.ui.main.OrientationDebugUiProvider
import io.github.alexolvin.partypad.ui.main.OrientationSourceProvider

/**
 * A no-op [ContentProvider] that runs once per process in the DEBUG build: the system
 * instantiates it at app startup (before the UI), and it installs the debug
 * [DebugPlaybackEventObserver] (so the `PP_EVT` lines are emitted, 4.3) and the
 * [DebugRenderersFactory] (so clips are captured as WAV, 4.3 / T-P4-1..3). The release
 * build never merges this manifest entry, so it never references the debug classes
 * (gate G6).
 */
class DebugInitProvider : ContentProvider() {

    override fun onCreate(): Boolean {
        val appContext = context ?: return true
        PlaybackEventObserverProvider.observer = DebugPlaybackEventObserver()
        RenderersFactoryProvider.factoryFor = { ctx, gainDbX10, eqDbX10 ->
            DebugRenderersFactory(ctx, gainDbX10, eqDbX10)
        }
        PlaybackEngine.playerDebugHook = DebugPlayerObserver::attach
        // WP5 §1.1: the crash-surviving file journal (ring in filesDir +
        // uncaught-exception handler); debug and preview only (gate G6).
        Journal.install(appContext)
        // UX4 §3.1 / DS4 §3: the «Диагностика» settings rows (diag source dir).
        DiagnosticsUiProvider.onShare = { DiagnosticsShare.share(appContext) }
        DiagnosticsUiProvider.onCrash = { throw IllegalStateException("journal crash test") }
        // WP4 §1.2: injectable orientation source + the «Ориентация» debug section.
        // The debug source wraps the real sensor (S20+ owner finding 2026-12-10),
        // so physical rotation drives the tiles and the inject buttons stay a pin.
        OrientationSourceProvider.factoryFor = { DebugOrientationSource(it) }
        OrientationDebugUiProvider.section = { OrientationDebugSection() }
        // UX8 §1: «Демо-состояние» section — re-seed with/without photos.
        DemoSeedUiProvider.section = { DemoSeedSection() }
        // WP4 §3a: live waveform window readback for the T-UX5-3a checks.
        DebugWaveformProbe.install()
        // DS1 §3.1: the demo-tile auto-seed for real-run visual captures
        // (real debug app only; skips the instrumented process, once per
        // install — `clear_data` re-arms it).
        DebugDemoSeed.install(appContext)
        // UX8 §1: tile-layer measurement logger for the rotation diagnosis.
        TileLayoutProbeLog.install()
        return true
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor? = null

    override fun getType(uri: Uri): String? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?,
    ): Int = 0
}
