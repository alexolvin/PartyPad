package io.github.alexolvin.partypad

import android.app.Activity
import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.State
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import io.github.alexolvin.partypad.config.ThemeMode
import io.github.alexolvin.partypad.config.Tunables
import io.github.alexolvin.partypad.Diagnostics
import io.github.alexolvin.partypad.data.AudioAvailability
import io.github.alexolvin.partypad.data.Availability
import io.github.alexolvin.partypad.domain.GridSpec
import io.github.alexolvin.partypad.domain.Tile
import io.github.alexolvin.partypad.media.SafUris
import io.github.alexolvin.partypad.media.TreeAccess
import io.github.alexolvin.partypad.ui.common.AccessDeniedDialog
import io.github.alexolvin.partypad.ui.editor.EditorActivity
import io.github.alexolvin.partypad.ui.main.GridScreen
import io.github.alexolvin.partypad.ui.main.OrientationSource
import io.github.alexolvin.partypad.ui.main.SettingsScreen
import io.github.alexolvin.partypad.ui.theme.PartyPadTheme
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext

/**
 * The participant grid (3.1). Portrait-locked (D3): the *grid* is fixed on the portrait screen;
 * each tile's *content* rotates to the device orientation (read from the sensor) so it stays
 * readable to the viewer.
 *
 * Immersive mode (3.1, D10): the system bars are hidden and the display stays on while the app is
 * in the foreground (T-P2-5); it goes off in the background (T-P2-6). The `Window` display-on
 * flag is set exactly once here (gate G9).
 *
 * P4 (3.2/3.8): all playback goes through [io.github.alexolvin.partypad.audio.PlaybackEngine] —
 * the single component that drives ExoPlayers. A short tap plays an available tile or opens the
 * editor; a long tap always opens the editor. Audio availability is checked at start and before
 * each play — the single place is [AudioAvailability.check] (3.8). `ProcessLifecycleOwner`
 * `ON_STOP` drives the background fade (3.2); the engine owns focus / becoming-noisy handling.
 */
class MainActivity : ComponentActivity() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val unavailableIds = mutableStateOf<Set<String>>(emptySet())

    // WP4 §3.4: the tile whose playback read was denied — the decision dialog
    // and the tree flow live here (the editor owns the same flow for binds).
    private val accessDeniedTile = mutableStateOf<Tile?>(null)
    private val treeAccess by lazy {
        val c = (application as PartyPadApplication).container
        TreeAccess(c.audioImporter, c.settings)
    }
    private val treeLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
            onTreePicked(if (res.resultCode == Activity.RESULT_OK) res.data?.data else null)
        }

    // U1: the manifest handles uiMode through configChanges (no recreation), so
    // the SYSTEM theme mode needs an explicit trigger to re-resolve on a night
    // change (U1-3 «палитра соответствует режиму» without restart).
    private val configTick = mutableStateOf(0)

    // REL5 §3: a .ppad opened/sent from a file manager («Открыть в PartyPad» /
    // «Поделиться → PartyPad») — the uri goes into the SAME import of the
    // settings screen (the «Заменить» dialog, the same atomicity); the sender's
    // read grant rides on the intent, so no all-files right is needed.
    private val incomingPpadUri = mutableStateOf<Uri?>(null)

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        configTick.value++
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.decorView.keepScreenOn = true
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.hide(WindowInsetsCompat.Type.systemBars())
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE

        // REL5 §3: capture the incoming .ppad uri before anything composes.
        incomingPpadUri.value = incomingPpadFrom(intent)

        val container = (application as PartyPadApplication).container
        val engine = container.playbackEngine
        engine.onOpenEditor = ::openEditor

        // 3.2: the app going to the background starts the fade-out.
        ProcessLifecycleOwner.get().lifecycle.addObserver(
            object : DefaultLifecycleObserver {
                override fun onStop(owner: LifecycleOwner) = engine.onAppStopped()
            },
        )
        setContent {
            // U1: theme applies immediately from DataStore (no restart).
            configTick.value
            val themeTag by container.settings.themeMode.collectAsState(initial = null)
            PartyPadTheme(ThemeMode.fromTag(themeTag)) {
                MainContent(
                    container = container,
                    orientationSource = container.orientationSource,
                    unavailableIds = unavailableIds,
                    incomingPpadUri = incomingPpadUri,
                    onIncomingPpadConsumed = { incomingPpadUri.value = null },
                    onTilesLoaded = ::checkAvailability,
                    onTileTap = ::onTileTap,
                    onTileLongTap = ::onTileLongTap,
                    onTilePlayPause = ::onTilePlayPause,
                )
                // WP4 §3.4: the owner's decision dialog on a denied playback read.
                if (accessDeniedTile.value != null) {
                    AccessDeniedDialog(
                        isInternal =
                            accessDeniedTile.value?.audioUri
                                ?.let { SafUris.isInternalVolume(Uri.parse(it)) } == true,
                        onAllow = {
                            val tile = accessDeniedTile.value
                            val uri = tile?.audioUri
                            if (tile != null && uri != null) {
                                treeLauncher.launch(treeAccess.treePickerIntent(Uri.parse(uri)))
                            } else {
                                onAccessDeniedCancel()
                            }
                        },
                        onCancel = ::onAccessDeniedCancel,
                    )
                }
            }
        }
    }

    /**
     * REL5 §3: the .ppad uri of an incoming VIEW / SEND intent, or null when
     * the intent carries no document (the launcher case). ACTION_SEND reads
     * EXTRA_STREAM; both actions arrive with FLAG_GRANT_READ_URI_PERMISSION
     * from the sender, so [PpadBackup.openImportStream] can open it through
     * the content resolver alone.
     */
    private fun incomingPpadFrom(intent: Intent?): Uri? = when (intent?.action) {
        Intent.ACTION_VIEW -> intent.data
        Intent.ACTION_SEND -> intent.getParcelableExtra(Intent.EXTRA_STREAM)
        else -> null
    }

    override fun onStart() {
        super.onStart()
        (application as PartyPadApplication).container.orientationSource.enable()
    }

    override fun onStop() {
        super.onStop()
        (application as PartyPadApplication).container.orientationSource.disable()
    }

    override fun onDestroy() {
        super.onDestroy()
        (application as PartyPadApplication).container.playbackEngine.release()
        scope.cancel()
    }

    // --- Gestures (3.2) -----------------------------------------------------

    /** Short tap: play an available tile, otherwise open the editor (3.2 / 3.8). */
    private fun onTileTap(tile: Tile) {
        val engine = (application as PartyPadApplication).container.playbackEngine
        // PLAY1 §1: while the tile's clip is transport-paused, any tap on the
        // tile — the button included — resumes it from the paused position.
        if (engine.isPaused(tile)) {
            engine.resumeTile(tile)
            return
        }
        when {
            tile.audioUri == null -> openEditor(tile)
            tile.id in unavailableIds.value -> {
                // UX2 §2.5: an unavailable track must not open the editor
                // silently — the reason comes first, then the editor.
                showTrackUnavailable()
                openEditor(tile)
            }
            else -> play(tile)
        }
    }

    /**
     * PLAY1 §1: the round button over a playing tile — pauses the clip while
     * it plays and resumes it while paused; a fading clip (nothing to pause)
     * keeps the old tap behaviour (restart from the beginning).
     */
    private fun onTilePlayPause(tile: Tile) {
        val engine = (application as PartyPadApplication).container.playbackEngine
        if (engine.isPaused(tile)) {
            engine.resumeTile(tile)
        } else if (!engine.pauseTile(tile)) {
            onTileTap(tile)
        }
    }

    /** Long tap: always open the editor (3.2, any state) — routed through the engine. */
    private fun onTileLongTap(tile: Tile) {
        (application as PartyPadApplication).container.playbackEngine.onTileLongTap(tile)
    }

    private fun openEditor(tile: Tile) {
        EditorActivity.launch(this, tile.id)
    }

    /** UX2 §2.5: short reason before the editor opens for an unavailable track. */
    private fun showTrackUnavailable() {
        Toast.makeText(this, getString(R.string.track_unavailable_toast), Toast.LENGTH_SHORT).show()
    }

    // --- Availability (3.8) -------------------------------------------------

    /**
     * Check every track-bearing tile and record the unavailable ones (3.8: at start). This is
     * the grid's source for the «нет трека» / «недоступен» badges.
     */
    private fun checkAvailability(tiles: List<Tile>) {
        scope.launch {
            val ids = withContext(Dispatchers.IO) {
                tiles.filter { it.audioUri != null }
                    .filter {
                        AudioAvailability.check(applicationContext, Uri.parse(it.audioUri!!)) !is
                            Availability.Available
                    }
                    .map { it.id }
                    .toSet()
            }
            unavailableIds.value = ids
        }
    }

    // --- Playout (delegated to the engine) ----------------------------------

    /**
     * Play [tile] after a fresh availability re-check (3.8: before each launch). If the track
     * became unavailable, flip the badge and open the editor instead; otherwise the engine plays
     * it (with its clip bounds, 3.5).
     */
    private fun play(tile: Tile) {
        scope.launch {
            val uriStr = tile.audioUri ?: return@launch
            val uri = Uri.parse(uriStr)
            val result =
                withContext(Dispatchers.IO) { AudioAvailability.check(applicationContext, uri) }
            if (result !is Availability.Available) {
                unavailableIds.value = unavailableIds.value + tile.id
                if (result is Availability.Denied) {
                    // WP4 §3.4: a denied read is the owner's decision, not a toast.
                    // WP5 §1.1: the show/skip decision goes to the journal with its reason.
                    Diagnostics.accessDialogDecision("play", true, uri, result.error)
                    accessDeniedTile.value = tile
                } else if (result is Availability.Failed) {
                    Diagnostics.accessDialogDecision("play", false, uri, result.error)
                    showTrackUnavailable()
                    openEditor(tile)
                }
                return@launch
            }
            Diagnostics.accessDialogDecision("play", false, uri, null)
            (application as PartyPadApplication).container.playbackEngine.onTileTap(tile)
        }
    }

    // --- Denied-read tree flow (WP4 §3.4) -----------------------------------

    /** The tree-picker result for the denied tile: grant, memorize, rebind, play. */
    internal fun onTreePicked(tree: Uri?) {
        val tile = accessDeniedTile.value
        accessDeniedTile.value = null
        if (tile == null) return
        scope.launch {
            val bind =
                if (tree != null && tile.audioUri != null && treeAccess.grantTree(tree)) {
                    try {
                        treeAccess.bindViaTree(Uri.parse(tile.audioUri), tree)
                    } catch (e: SecurityException) {
                        // WP4 §3.4 (S20+ 2026-12-10): the tree grant is taken and
                        // persisted, but the provider still denies the probe
                        // (Samsung delegates media opens to MediaStore) — the tile
                        // stays without a track instead of a FATAL crash.
                        Diagnostics.accessDialogDecision("tree-bind", true, Uri.parse(tile.audioUri), e)
                        null
                    }
                } else {
                    null
                }
            if (bind != null) {
                val bound = tile.copy(
                    audioUri = bind.uri,
                    audioDisplayName = bind.displayName,
                    audioDurationMs = bind.durationMs,
                    startMs = 0L,
                    endMs = bind.durationMs,
                )
                (application as PartyPadApplication).container.tileRepository.save(bound)
                unavailableIds.value = unavailableIds.value - bound.id
                play(bound)
            } else {
                // «Отмена» or a folder without the file: the tile stays without a track.
                clearTileTrack(tile)
            }
        }
    }

    /** WP4 §3.4 «Отмена» on the grid: the tile stays without a track + reason. */
    internal fun onAccessDeniedCancel() {
        val tile = accessDeniedTile.value
        accessDeniedTile.value = null
        if (tile != null) clearTileTrack(tile)
    }

    private fun clearTileTrack(tile: Tile) {
        scope.launch {
            (application as PartyPadApplication).container.tileRepository.save(
                tile.copy(
                    audioUri = null,
                    audioDisplayName = null,
                    audioDurationMs = null,
                    startMs = null,
                    endMs = null,
                ),
            )
            unavailableIds.value = unavailableIds.value - tile.id
        }
        Toast.makeText(this, getString(R.string.track_not_bound_toast), Toast.LENGTH_SHORT).show()
    }
}

@Composable
private fun MainContent(
    container: AppContainer,
    orientationSource: OrientationSource,
    unavailableIds: State<Set<String>>,
    // REL5 §3: an opened/sent .ppad uri — it opens the settings screen with
    // the import already running (the «Заменить» dialog of the existing flow).
    incomingPpadUri: State<Uri?>,
    onIncomingPpadConsumed: () -> Unit,
    onTilesLoaded: (List<Tile>) -> Unit,
    onTileTap: (Tile) -> Unit,
    onTileLongTap: (Tile) -> Unit,
    onTilePlayPause: (Tile) -> Unit,
) {
    var showSettings by remember { mutableStateOf(false) }
    val angle by orientationSource.angle.collectAsState(initial = 0)
    val gridLong by container.settings.gridLong.collectAsState(initial = Tunables.gridLongDefault)
    val gridShort by container.settings.gridShort.collectAsState(initial = Tunables.gridShortDefault)
    // PGN1: the page count of the swipable grid pager (settings stepper).
    val gridPages by container.settings.gridPages.collectAsState(initial = Tunables.gridPagesDefault)
    // PGN2: per-page display names; long press on the grid title renames one.
    val pageNames by container.settings.pageNames.collectAsState(initial = emptyList())
    val renameScope = rememberCoroutineScope()
    // DS3 §2.4: the main-screen background follows the stored key (null/unknown = auto).
    val bgColorTag by container.settings.bgColor.collectAsState(initial = null)
    val spec = remember(gridLong, gridShort) {
        GridSpec(
            gridLong.coerceIn(Tunables.gridLongMin, Tunables.gridLongMax),
            gridShort.coerceIn(Tunables.gridShortMin, Tunables.gridShortMax),
        )
    }
    // Reactive (like gridLong/gridShort above): the grid re-renders on any tiles-table change, so
    // a name/photo edit is reflected without a manual reload. The initial emission is the
    // already-seeded store.
    val tiles by container.tileRepository.observeAll().collectAsState(initial = emptyList())
    // Re-check audio availability whenever the tile set changes (3.8: at start).
    LaunchedEffect(tiles) { onTilesLoaded(tiles) }
    // P6 (3.6): the grid's animation overlay draws only from the engine StateFlow.
    val playback by container.playbackEngine.uiState.collectAsState()
    // Settings is a conditional composable (not a nav destination); without this the hardware
    // back key finishes the Activity and leaves the app (T-P4-4 fade-stepper flow relies on it).
    BackHandler(enabled = showSettings) { showSettings = false }
    // REL5 §3: the incoming .ppad opens the settings screen on the first frame
    // and hands its uri to the import dialog; the parent clears the state.
    val incomingPpad = incomingPpadUri.value
    LaunchedEffect(incomingPpad) {
        if (incomingPpad != null) {
            showSettings = true
            onIncomingPpadConsumed()
        }
    }
    if (showSettings) {
        SettingsScreen(
            container = container,
            bgColor = bgColorTag,
            initialImportUri = incomingPpad,
            onBack = { showSettings = false },
        )
    } else {
        GridScreen(
            spec = spec,
            tiles = tiles,
            pages = gridPages,
            pageNames = pageNames,
            angle = angle,
            unavailableIds = unavailableIds.value,
            photoImporter = container.photoImporter,
            playback = playback,
            bgKey = bgColorTag,
            onSettingsClick = { showSettings = true },
            onTileTap = onTileTap,
            onTileLongTap = onTileLongTap,
            onPlayPause = onTilePlayPause,
            onPageNameSet = { page, name ->
                renameScope.launch { container.settings.setPageName(page, name) }
            },
        )
    }
}
