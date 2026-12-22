package io.github.alexolvin.partypad.ui.editor

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import io.github.alexolvin.partypad.audio.PlaybackEngine
import io.github.alexolvin.partypad.config.ThemeMode
import io.github.alexolvin.partypad.config.Tunables
import io.github.alexolvin.partypad.AppContainer
import io.github.alexolvin.partypad.Diagnostics
import io.github.alexolvin.partypad.PartyPadApplication
import io.github.alexolvin.partypad.R
import io.github.alexolvin.partypad.domain.GridSpec
import io.github.alexolvin.partypad.domain.NameLimit
import io.github.alexolvin.partypad.domain.PhotoTransform
import io.github.alexolvin.partypad.domain.PlaybackUiState
import io.github.alexolvin.partypad.domain.PositionMover
import io.github.alexolvin.partypad.domain.TimeCode
import io.github.alexolvin.partypad.domain.Tile
import io.github.alexolvin.partypad.domain.TileColor
import io.github.alexolvin.partypad.domain.WaveformGeometry
import io.github.alexolvin.partypad.domain.WaveformPeaks
import io.github.alexolvin.partypad.domain.isActive
import io.github.alexolvin.partypad.domain.isFading
import io.github.alexolvin.partypad.media.AudioBind
import io.github.alexolvin.partypad.media.PhotoBounds
import io.github.alexolvin.partypad.media.SafUris
import io.github.alexolvin.partypad.media.TreeAccess
import io.github.alexolvin.partypad.ui.common.AccessDeniedDialog
import io.github.alexolvin.partypad.ui.theme.PartyPadTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.EnumSet

/**
 * The working copy of a tile while it is being edited (UX2 §3). Every field is
 * written to the store as it changes — [name] with a debounce
 * ([Tunables.nameSaveDebounceMs]), everything else immediately (§3.1.2); the
 * numeric Start/End fields of P3 are gone: the clip lives as milliseconds
 * ([startMs]/[endMs]) moved by the waveform handles and nudges (§3.6.1).
 */
data class EditorDraft(
    val photoRelPath: String? = null,
    val name: String = "",
    val color: TileColor = TileColor.GREY,
    val photoTransform: PhotoTransform = PhotoTransform.Identity,
    val audioUri: String? = null,
    val audioDisplayName: String? = null,
    val audioDurationMs: Long? = null,
    val startMs: Long? = null,
    val endMs: Long? = null,
    /** UX3 §1: the three per-tile playback params, persisted on slider release. */
    val fadeInMs: Int = Tunables.fadeInDefaultMs,
    val fadeOutMs: Int = Tunables.fadeOutDefaultMs,
    val gainDbX10: Int = Tunables.gainDefaultDbX10,
    /** UX12 §2: the five EQ band values in tenths of a dB (0 by default). */
    val eqDbX10: List<Int> = List(Tunables.eqBandCount) { Tunables.eqDefaultDbX10 },
)

/**
 * The tile editor (UX2 §3). Launched from the grid by long-tap (any state) or a
 * short tap on a tile with no usable track (3.2). There is no Save button: each
 * change (photo, name, color, framing, position, clip) is persisted by itself;
 * closing the editor (back) mid-typing still loses nothing — a pending write is
 * flushed in [onDestroy].
 *
 * Portrait-locked (UX4 §1.1, AndroidManifest); not exported.
 */
class EditorActivity : ComponentActivity() {

    companion object {
        private const val TAG = "PP_Editor"
        const val EXTRA_TILE_ID = "tile_id"

        fun launch(context: Context, tileId: String) {
            context.startActivity(
                Intent(context, EditorActivity::class.java).putExtra(EXTRA_TILE_ID, tileId),
            )
        }
    }

    // Held as a val so onDestroy cancels the job member directly: importing the
    // CoroutineScope.cancel extension next to Job.cancel() calls trips lint
    // MemberExtensionConflict.
    private val scopeJob = SupervisorJob()
    private val scope = CoroutineScope(scopeJob + Dispatchers.Main.immediate)

    /** Process-scoped scope for the last write of [onDestroy] (outlives the activity). */
    private val flushScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private lateinit var container: AppContainer
    private lateinit var tileId: String

    private val allTiles = mutableStateOf(emptyList<Tile>())
    private val draft = mutableStateOf(EditorDraft())

    // U1: same live uiMode trigger as MainActivity (configChanges handles the
    // night change; the theme must re-resolve without a restart).
    private val configTick = mutableStateOf(0)

    // U2 waveform editor state: the envelope + its loading flag, the playhead
    // (editor-local; not a Tile field) and the preview pause flag. UX4 §2.4: the
    // «selected handle» is gone — each boundary nudges by its own «◀ ▶» pair.
    private val peaks = mutableStateOf<WaveformPeaks.Peaks?>(null)
    private val peaksLoading = mutableStateOf(false)
    private val playheadMs = mutableStateOf(0L)
    private val previewPaused = mutableStateOf(false)

    // UX12 §1: playback has occurred since the editor opened — the «^»
    // boundary buttons stay disabled until the first preview run. The
    // playhead itself is NOT reset by Stop (DS3 §1.2), so after a run the
    // buttons take the position where the sound stopped.
    private val hasPlaybackOccurred = mutableStateOf(false)

    // DS2 §3.8: the reset-bounds confirmation dialog; [previewSource] names the
    // playback button that started the running preview — the screen tints it
    // with the accent while the preview plays.
    private val resetConfirmVisible = mutableStateOf(false)
    // DEL1: the delete-tile confirmation — «Удалить эту плитку?» with
    // «Отмена» / «Удалить»; on confirm the row is deleted and the editor
    // finishes back to the grid.
    private val deleteConfirmVisible = mutableStateOf(false)
    private val previewSource = mutableStateOf<PreviewSource?>(null)

    /** DS3 §1.2: the (from, to) window the running preview plays. The engine's
     *  progress is clip-relative (ExoPlayer clipping reports 0 at the clip
     *  start), so the playhead maps it onto THIS window — «Последние 4 с»
     *  plays the last-4 s clip and its playhead starts at end−4 s, not at the
     *  segment start. */
    private var previewWindowMs: Pair<Long, Long>? = null

    // UX2 §3.3.1: the photo bottom sheet state.
    private val showPhotoSheet = mutableStateOf(false)

    // WP4 §3.4: the denied-read decision dialog; [pendingAccessUri] is the URI
    // whose read was denied, kept until the tree flow resolves it.
    private val accessDenied = mutableStateOf<Uri?>(null)
    private var pendingAccessUri: Uri? = null

    // internal: the WP4 §3 instrumented test drives the tree flow directly.
    internal val treeAccess by lazy { TreeAccess(container.audioImporter, container.settings) }

    // --- Instant persistence (UX2 §3.1.2) ------------------------------------
    // DS3 §1.1: a save writes only the column group that actually changed
    // (partial updates), queued per group and coalesced by [markPersist]'s
    // loop. The old single full-row write let a stale or default draft
    // overwrite name/photo/color/track with defaults; partial updates make
    // that impossible by construction.
    private enum class TileField { NAME, COLOR, PHOTO, BOUNDS, AUDIO, PARAMS, EQ }

    private var namePersistJob: Job? = null
    private val dirtyFields = EnumSet.noneOf(TileField::class.java)
    private var flushInFlight = false

    /** The draft was edited before [loadInitial] filled it in: the fill-in
     *  must not clobber the owner's early typing with the stored row. */
    private var draftTouched = false

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        configTick.value++
    }

    private var cameraTempUri: Uri? = null

    private val takePhotoLauncher =
        registerForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
            if (ok) cameraTempUri?.let { importPhoto(it, isCamera = true) }
        }
    private val pickMediaLauncher =
        registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
            if (uri != null) importPhoto(uri, isCamera = false)
        }
    // WP4 §3 (S20+ 2026-12-10): the READ_MEDIA_AUDIO runtime request that gates
    // the audio picker on API 33+ (the picker hands back MediaStore audio URIs
    // whose delegated opens deny without it). The picker opens either way — the
    // bind's decision dialog covers a denial — and the result is journaled.
    private val audioPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            Diagnostics.log("read_media_audio runtime request granted=$granted")
            launchAudioPicker()
        }

    // WP4 §3.2: OpenDocument via StartActivityForResult so the picker's action
    // and the system grant flags are journaled with the bind.
    private val pickAudioLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
            val data = res.data
            if (data != null) {
                Diagnostics.log(
                    "picker action=${data.action}" +
                        " flags_read=${data.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0}" +
                        " flags_persistable=" +
                        "${data.flags and Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION != 0}",
                    data.data,
                )
            }
            if (res.resultCode == Activity.RESULT_OK) data?.data?.let(::bindAudio)
        }

    // WP4 §3.4: the tree picker of the «Разрешить» dialog.
    private val treeLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
            onTreePicked(if (res.resultCode == Activity.RESULT_OK) res.data?.data else null)
        }

    // WP4 §2.2: the crop screen returns the framed transform; the frame aspect
    // (the tile content aspect) is reported by the editor geometry.
    private val cropFrameAspect = mutableStateOf(1f)
    private val cropLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
            val data = res.data
            if (res.resultCode == Activity.RESULT_OK && data != null) {
                // UX6 §2: the clamp bounds follow the photo's Cover fractions in
                // the frame aspect (the crop screen clamped with the same cover,
                // this re-clamps defensively on the stored draft).
                val aspect = PhotoBounds.aspect(
                    container.photoImporter.photoFile(draft.value.photoRelPath),
                )
                val cover = if (aspect != null) {
                    PhotoTransform.coverFractions(aspect, cropFrameAspect.value)
                } else {
                    1f to 1f
                }
                draft.value = draft.value.copy(
                    photoTransform = PhotoTransform.clamp(
                        PhotoTransform(
                            scale = data.getFloatExtra(
                                PhotoCropActivity.EXTRA_SCALE,
                                PhotoTransform.Identity.scale,
                            ),
                            offsetX = data.getFloatExtra(
                                PhotoCropActivity.EXTRA_OFFSET_X,
                                PhotoTransform.Identity.offsetX,
                            ),
                            offsetY = data.getFloatExtra(
                                PhotoCropActivity.EXTRA_OFFSET_Y,
                                PhotoTransform.Identity.offsetY,
                            ),
                        ),
                        cover.first,
                        cover.second,
                    ),
                )
                markPersist(TileField.PHOTO)
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        container = (application as PartyPadApplication).container
        tileId = requireNotNull(intent.getStringExtra(EXTRA_TILE_ID)) { "tile_id is missing" }
        loadInitial()
        setContent {
            // U1: same theme source as the grid; applies without restart.
            configTick.value
            val themeTag by container.settings.themeMode.collectAsState(initial = null)
            val angle by container.orientationSource.angle.collectAsState(initial = 0)
            val gridLong by container.settings.gridLong.collectAsState(initial = Tunables.gridLongDefault)
            val gridShort by container.settings.gridShort.collectAsState(initial = Tunables.gridShortDefault)
            val spec = remember(gridLong, gridShort) {
                GridSpec(
                    gridLong.coerceIn(Tunables.gridLongMin, Tunables.gridLongMax),
                    gridShort.coerceIn(Tunables.gridShortMin, Tunables.gridShortMax),
                )
            }
            PartyPadTheme(ThemeMode.fromTag(themeTag)) {
                // U2: the playhead tracks the engine while the preview plays
                // (U2-6: the engine's 16 ms uiTick is well inside the 50 ms
                // tolerance); a real drag replaces it when playback is idle.
                val uiState by container.playbackEngine.uiState.collectAsState(
                    initial = PlaybackUiState(),
                )
                LaunchedEffect(uiState) {
                    val snapshot = uiState
                    // DS3 §1.2: the playhead tracks the actual player position while
                    // the preview plays AND through the clip-end fade tail — only a
                    // fully finished preview releases the window.
                    if (snapshot.tileId == PlaybackEngine.PREVIEW_TILE_ID &&
                        (snapshot.state.isActive || snapshot.state.isFading)
                    ) {
                        val bounds = clipBounds(draft.value) ?: return@LaunchedEffect
                        // DS3 §1.2: map the clip-relative progress onto the window
                        // the preview actually plays, clamped to the current bounds.
                        val window = previewWindowMs ?: (bounds.first to bounds.second)
                        val next = WaveformGeometry.playheadFromProgress(
                            window.first, window.second, snapshot.progress,
                        )
                        playheadMs.value = WaveformGeometry.clampPlayhead(
                            next, bounds.first, bounds.second,
                        )
                    } else if (snapshot.tileId == PlaybackEngine.PREVIEW_TILE_ID) {
                        // DS2 §3.8: the preview ran to its end — no button stays
                        // accent-tinted.
                        previewSource.value = null
                        previewWindowMs = null
                    }
                }
                EditorScreen(
                    draft = draft.value,
                    tiles = allTiles.value,
                    gridSpec = spec,
                    angle = angle,
                    position = currentPosition() + 1,
                    photoImporter = container.photoImporter,
                    waveform = waveformUi(draft.value),
                    showPhotoSheet = showPhotoSheet.value,
                    playingSource = previewSource.value,
                    onNameChange = ::onNameChange,
                    onColorChange = ::onColorChange,
                    onTransformChange = ::onTransformChange,
                    onPencilClick = { showPhotoSheet.value = true },
                    onCropPhoto = {
                        showPhotoSheet.value = false
                        draft.value.photoRelPath?.let(::launchCrop)
                    },
                    onFrameAspect = { cropFrameAspect.value = it },
                    onDismissSheet = { showPhotoSheet.value = false },
                    onTakePhoto = {
                        showPhotoSheet.value = false
                        takePhoto()
                    },
                    onChoosePhoto = {
                        showPhotoSheet.value = false
                        chooseFromGallery()
                    },
                    onRemovePhoto = {
                        showPhotoSheet.value = false
                        removePhoto()
                    },
                    onPickAudio = ::chooseTrack,
                    onWaveformAction = ::onWaveformAction,
                    onMoveTo = ::moveTo,
                    onFadeInChange = ::onFadeInChange,
                    onFadeOutChange = ::onFadeOutChange,
                    onGainChange = ::onGainChange,
                    // UX12 §1/§2: the quantized playback position for the «^»
                    // buttons, the first-run flag and the EQ band changes.
                    boundaryTargetMs = TimeCode(playheadMs.value).quantizedMs(),
                    hasPlayback = hasPlaybackOccurred.value,
                    onEqChange = ::onEqChange,
                    onEqReset = ::onEqReset,
                    // DEL1: the delete button under the equalizer.
                    onDeleteTile = { deleteConfirmVisible.value = true },
                    // DS5 §2.1: the «‹» in the top panel. Every change is
                    // persisted as it happens and onDestroy flushes pending
                    // writes, so finishing loses nothing.
                    onBack = { finish() },
                )
                // WP4 §3.4: the owner's decision dialog on a denied read.
                if (accessDenied.value != null) {
                    AccessDeniedDialog(
                        isInternal =
                            accessDenied.value?.let { SafUris.isInternalVolume(it) } == true,
                        onAllow = {
                            accessDenied.value = null
                            pendingAccessUri?.let { pending ->
                                treeLauncher.launch(treeAccess.treePickerIntent(pending))
                            }
                        },
                        onCancel = ::onAccessDeniedCancel,
                    )
                }
                // DS2 §3.8: the reset-bounds confirmation — «Сбросить границы
                // отрезка?» with «Отмена» / «Сбросить»; the Snackbar undo is
                // gone.
                if (resetConfirmVisible.value) {
                    AlertDialog(
                        onDismissRequest = { resetConfirmVisible.value = false },
                        title = {
                            Text(stringResource(R.string.editor_reset_dialog_title))
                        },
                        confirmButton = {
                            TextButton(
                                onClick = {
                                    resetConfirmVisible.value = false
                                    applyResetBounds()
                                },
                                modifier = Modifier.testTag("btn_reset_confirm"),
                            ) {
                                Text(stringResource(R.string.editor_reset_confirm))
                            }
                        },
                        dismissButton = {
                            TextButton(
                                onClick = { resetConfirmVisible.value = false },
                                modifier = Modifier.testTag("btn_reset_cancel"),
                            ) {
                                Text(stringResource(R.string.editor_reset_cancel))
                            }
                        },
                        modifier = Modifier.testTag("reset_confirm_dialog"),
                    )
                }
                // DEL1: the delete-tile confirmation — on confirm the row is
                // deleted, positions compact, the photo file goes, and the
                // editor finishes back to the grid.
                if (deleteConfirmVisible.value) {
                    AlertDialog(
                        onDismissRequest = { deleteConfirmVisible.value = false },
                        title = {
                            Text(stringResource(R.string.editor_delete_dialog_title))
                        },
                        confirmButton = {
                            TextButton(
                                onClick = {
                                    deleteConfirmVisible.value = false
                                    onEditorDeleteTile()
                                },
                                modifier = Modifier.testTag("btn_delete_confirm"),
                            ) {
                                Text(stringResource(R.string.editor_delete_confirm))
                            }
                        },
                        dismissButton = {
                            TextButton(
                                onClick = { deleteConfirmVisible.value = false },
                                modifier = Modifier.testTag("btn_delete_cancel"),
                            ) {
                                Text(stringResource(R.string.editor_delete_cancel))
                            }
                        },
                        modifier = Modifier.testTag("delete_confirm_dialog"),
                    )
                }
            }
        }
    }

    override fun onDestroy() {
        // U2: the editor preview stops with the editor (no fade — the engine's
        // stopPreview goes through LONG_TAP, which is a hard stop).
        container.playbackEngine.stopPreview()
        // UX2 §3.1.2: a pending name write (or a queued persist) must survive the
        // close — flushing on a scope that outlives the activity loses nothing.
        // The isActive check must happen BEFORE cancel: a cancelled job reports
        // inactive, and its queued persist would be dropped with it.
        val nameWritePending = namePersistJob?.isActive == true
        namePersistJob?.cancel()
        // DS3 §1.1: the queued groups (plus a name edit whose debounce job had
        // not fired yet) are flushed on the scope that outlives the activity.
        val pending = dirtyFields.toSet()
        dirtyFields.clear()
        if (pending.isNotEmpty() || nameWritePending) {
            val groups =
                pending + (if (nameWritePending) setOf(TileField.NAME) else emptySet())
            flushScope.launch { persistGroups(groups) }
        }
        super.onDestroy()
        scopeJob.cancel()
    }

    private fun currentPosition(): Int =
        allTiles.value.firstOrNull { it.id == tileId }?.position ?: 0

    private fun loadInitial() {
        scope.launch {
            val tiles = container.tileRepository.loadAll()
            allTiles.value = tiles
            val t = tiles.firstOrNull { it.id == tileId }
            // DS3 §1.1: journal line — the fill-in either finds the row or the
            // editor stays on the default draft; on screen the two look the
            // same, so the journal must tell them apart.
            Diagnostics.log(
                "editor load found=" + (t != null) +
                    " name_len=" + (t?.name?.length ?: -1) +
                    " audio_dur=" + (t?.audioDurationMs ?: -1),
            )
            if (t != null && !draftTouched) {
                draft.value = EditorDraft(
                    photoRelPath = t.photoPath,
                    name = t.name,
                    color = t.color,
                    photoTransform = t.photoTransform,
                    audioUri = t.audioUri,
                    audioDisplayName = t.audioDisplayName,
                    audioDurationMs = t.audioDurationMs,
                    startMs = t.startMs,
                    endMs = t.endMs,
                    fadeInMs = t.fadeInMs,
                    fadeOutMs = t.fadeOutMs,
                    gainDbX10 = t.gainDbX10,
                    eqDbX10 = t.eqDbX10,
                )
            }
            loadWaveform(t?.audioUri)
        }
    }

    // --- Instant persistence (UX2 §3.1.2) ------------------------------------

    /** Name typing: debounced write (§3.1.2, [Tunables.nameSaveDebounceMs]). */
    private fun onNameChange(value: String) {
        draftTouched = true
        draft.value = draft.value.copy(name = NameLimit.truncate(value))
        namePersistJob?.cancel()
        namePersistJob = scope.launch {
            delay(Tunables.nameSaveDebounceMs)
            markPersist(TileField.NAME)
        }
    }

    /** Everything else writes immediately (§3.1.2). */
    private fun onColorChange(color: TileColor) {
        draftTouched = true
        draft.value = draft.value.copy(color = color)
        markPersist(TileField.COLOR)
    }

    private fun onTransformChange(transform: PhotoTransform) {
        draftTouched = true
        draft.value = draft.value.copy(photoTransform = transform)
        markPersist(TileField.PHOTO)
    }

    /**
     * Coalescing flush: every change queues its field group; the loop writes
     * the newest draft values of the dirty groups only ([persistGroups]), so
     * one burst of gestures costs one write and no untouched column is ever
     * rewritten. [flushInFlight] keeps the loop single.
     */
    private fun markPersist(field: TileField) {
        dirtyFields.add(field)
        if (!flushInFlight) {
            flushInFlight = true
            scope.launch {
                while (true) {
                    val groups = dirtyFields.toSet()
                    dirtyFields.clear()
                    if (groups.isEmpty()) {
                        flushInFlight = false
                        return@launch
                    }
                    persistGroups(groups)
                }
            }
        }
    }

    /** DS3 §1.1: the partial write of [groups] + its journal line — the log
     *  then shows exactly which columns each save touched and with which
     *  values, which is what the owner's report could not show before. */
    private suspend fun persistGroups(groups: Set<TileField>) {
        val d = draft.value
        val repo = container.tileRepository
        if (TileField.NAME in groups) repo.updateName(tileId, NameLimit.truncate(d.name))
        if (TileField.COLOR in groups) repo.updateColor(tileId, d.color)
        if (TileField.PHOTO in groups) repo.updatePhoto(tileId, d.photoRelPath, d.photoTransform)
        if (TileField.BOUNDS in groups) repo.updateBounds(tileId, d.startMs, d.endMs)
        if (TileField.AUDIO in groups) {
            repo.updateAudio(
                tileId,
                d.audioUri,
                d.audioDisplayName,
                d.audioDurationMs,
                d.startMs,
                d.endMs,
            )
        }
        if (TileField.PARAMS in groups) {
            repo.updateParams(tileId, d.fadeInMs, d.fadeOutMs, d.gainDbX10)
        }
        if (TileField.EQ in groups) repo.updateEq(tileId, d.eqDbX10)
        val sb = StringBuilder("tile persist groups=")
            .append(groups.joinToString(",") { it.name.lowercase() })
            .append(" pos=").append(currentPosition())
        if (TileField.COLOR in groups) sb.append(" color=").append(d.color.key)
        if (TileField.NAME in groups) sb.append(" name_len=").append(d.name.length)
        if (TileField.PHOTO in groups) {
            sb.append(" photo=").append(if (d.photoRelPath != null) 1 else 0)
        }
        if (TileField.BOUNDS in groups) {
            sb.append(" start=").append(d.startMs).append(" end=").append(d.endMs)
        }
        if (TileField.AUDIO in groups) {
            sb.append(" dur=").append(d.audioDurationMs)
                .append(" start=").append(d.startMs)
                .append(" end=").append(d.endMs)
        }
        if (TileField.EQ in groups) {
            sb.append(" eq=").append(d.eqDbX10.joinToString(","))
        }
        Diagnostics.log(sb.toString())
    }

    // --- UX3 §1.5: per-tile params (slider release writes by itself) ---------

    private fun onFadeInChange(ms: Int) {
        draft.value = draft.value.copy(fadeInMs = ms.coerceIn(Tunables.fadeInMinMs, Tunables.fadeInMaxMs))
        markPersist(TileField.PARAMS)
    }

    private fun onFadeOutChange(ms: Int) {
        draft.value = draft.value.copy(fadeOutMs = ms.coerceIn(Tunables.fadeOutMinMs, Tunables.fadeOutMaxMs))
        markPersist(TileField.PARAMS)
    }

    private fun onGainChange(gainDbX10: Int) {
        val clamped = gainDbX10.coerceIn(Tunables.gainMinDbX10, Tunables.gainMaxDbX10)
        draft.value = draft.value.copy(gainDbX10 = clamped)
        markPersist(TileField.PARAMS)
        // UX8 §2 (owner scenario): the slider retargets the sound playing
        // right now — a grid-started clip included — regardless of where the
        // sound started. The engine applies it only while the playing clip
        // belongs to THIS tile; no-op while nothing plays (the next player
        // starts with the draft's gain).
        val applied = container.playbackEngine.retargetLiveGain(tileId, clamped)
        Diagnostics.log(
            "ux8 onGainChange: gain=$clamped applied=$applied" +
                " previewActive=${container.playbackEngine.isPreviewActive}",
        )
    }

    /** UX12 §2: one EQ band moved — clamp to ±20 dB, persist the group and
     *  retarget the live processor through the same path as the volume
     *  (UX8 [io.github.alexolvin.partypad.audio.LiveEqSink]). */
    private fun onEqChange(band: Int, dbX10: Int) {
        val clamped = dbX10.coerceIn(Tunables.eqMinDbX10, Tunables.eqMaxDbX10)
        val current = draft.value.eqDbX10
        if (band !in current.indices || current[band] == clamped) return
        val updated = current.toMutableList().apply { set(band, clamped) }
        draft.value = draft.value.copy(eqDbX10 = updated)
        markPersist(TileField.EQ)
        val applied = container.playbackEngine.retargetLiveEq(
            tileId,
            IntArray(Tunables.eqBandCount) { i ->
                updated.getOrElse(i) { Tunables.eqDefaultDbX10 }
                    .coerceIn(Tunables.eqMinDbX10, Tunables.eqMaxDbX10)
            },
        )
        Diagnostics.log(
            "ux12 onEqChange: band=$band db_x10=$clamped applied=$applied" +
                " previewActive=${container.playbackEngine.isPreviewActive}",
        )
    }

    /** EDT1 §2: double tap on the EQ panel — every band back to 0 dB through
     *  the same persist + live-retarget path as a single band move. The EQ
     *  processor stays in the chain (all bands flat, the buffer is copied
     *  byte-identically), so the next band move retargets live without a
     *  player rebuild. A no-op while the EQ is already flat. */
    private fun onEqReset() {
        val current = draft.value.eqDbX10
        val zeros = List(Tunables.eqBandCount) { Tunables.eqDefaultDbX10 }
        if (current == zeros) return
        draft.value = draft.value.copy(eqDbX10 = zeros)
        markPersist(TileField.EQ)
        val applied = container.playbackEngine.retargetLiveEq(
            tileId,
            IntArray(Tunables.eqBandCount) { Tunables.eqDefaultDbX10 },
        )
        Diagnostics.log(
            "edt1 onEqReset: applied=$applied" +
                " previewActive=${container.playbackEngine.isPreviewActive}",
        )
    }

    /** DEL1: on confirm — delete the row (compaction + top-up in the
     *  repository), delete the tile's photo file, return to the grid. */
    private fun onEditorDeleteTile() {
        scope.launch {
            val row = container.tileRepository.loadAll().firstOrNull { it.id == tileId }
            container.tileRepository.deleteTile(tileId)
            val draftPhoto = draft.value.photoRelPath
            draftPhoto?.let { container.photoImporter.deletePhoto(it) }
            row?.photoPath?.let { path ->
                if (path != draftPhoto) container.photoImporter.deletePhoto(path)
            }
            Diagnostics.log("del1 onEditorDeleteTile: id=$tileId draftPhoto=$draftPhoto")
            finish()
        }
    }

    // --- Position (§3.5) ------------------------------------------------------

    /** Mini-map tap: remove + insert via [PositionMover], store written at once. */
    private fun moveTo(position1: Int) {
        val tiles = allTiles.value
        val current = tiles.firstOrNull { it.id == tileId } ?: return
        val target = position1 - 1
        if (target == current.position || target !in tiles.indices) return
        scope.launch {
            // The move rewrites the WHOLE store, so it must run on a fresh
            // load: [allTiles] is a snapshot from onCreate and field edits are
            // persisted independently — overwriting from the stale copy would
            // wipe them (§3.1.2: every change persists by itself).
            val fresh = container.tileRepository.loadAll()
            val cur = fresh.firstOrNull { it.id == tileId } ?: return@launch
            if (target !in fresh.indices) return@launch
            val newOrder = PositionMover.move(fresh, cur.position, target)
            container.tileRepository.replaceAll(newOrder)
            allTiles.value = newOrder
        }
    }

    // --- Waveform (U2 + UX2 §3.6) ---------------------------------------------

    /**
     * (Re)load the waveform envelope for [uri] off the main thread (Rule 1: the
     * peaks come from the shared [io.github.alexolvin.partypad.audio.PcmDecoder]
     * via [io.github.alexolvin.partypad.audio.WaveformPeaksService]). A stale
     * result is dropped when the track changed while it was decoding.
     */
    private fun loadWaveform(uri: String?) {
        scope.launch {
            if (uri == null) {
                peaks.value = null
                peaksLoading.value = false
                return@launch
            }
            peaksLoading.value = true
            val result = withContext(Dispatchers.IO) {
                container.waveformPeaksService.peaksFor(uri)
            }
            if (draft.value.audioUri == uri) {
                peaks.value = result
                peaksLoading.value = false
                if (result == null) Log.w(TAG, "waveform peaks unavailable for $uri")
            }
        }
    }

    /** (start, end) ms of the draft clip; a null bound means the whole file. */
    private fun clipBounds(d: EditorDraft): Pair<Long, Long>? {
        val duration = d.audioDurationMs ?: return null
        val start = d.startMs ?: 0L
        val end = d.endMs ?: duration
        return Pair(start, end)
    }

    /**
     * The synthetic clip the engine plays for the preview: same [Tile] shape as
     * a grid tile, so the machine, the pool and the observer lines behave
     * identically (U2-5/U2-8). [id] is [PlaybackEngine.PREVIEW_TILE_ID].
     */
    private fun previewTile(d: EditorDraft, startMs: Long, endMs: Long): Tile = Tile(
        id = PlaybackEngine.PREVIEW_TILE_ID,
        position = 0,
        name = d.name,
        audioUri = d.audioUri,
        audioDisplayName = d.audioDisplayName,
        audioDurationMs = d.audioDurationMs,
        startMs = startMs,
        endMs = endMs,
        // UX3 §1.5: the preview ▶ plays with the draft's three params;
        // UX12 §2: the five EQ bands ride along so the preview sounds the draft.
        fadeInMs = d.fadeInMs,
        fadeOutMs = d.fadeOutMs,
        gainDbX10 = d.gainDbX10,
        eqDbX10 = d.eqDbX10,
    )

    /** Play the draft clip from [fromMs] (null = the playhead; a playhead at or
     *  past the end falls back to Start so Play always has a clip to play).
     *  DS2 §3.8: [source] names the button that started the run so the screen
     *  can tint it with the accent. */
    private fun playPreview(fromMs: Long?, source: PreviewSource) {
        val d = draft.value
        val bounds = clipBounds(d) ?: return
        val from = (fromMs ?: playheadMs.value)
            .coerceIn(bounds.first, maxOf(bounds.second - Tunables.minClipMs, bounds.first))
        previewPaused.value = false
        playheadMs.value = from
        // UX12 §1: from the first run on, the «^» buttons have a position.
        hasPlaybackOccurred.value = true
        previewWindowMs = from to bounds.second
        previewSource.value = source
        Diagnostics.log(
            "editor preview state -> PLAYING from=$from to=${bounds.second} source=$source",
        )
        container.playbackEngine.startPreview(previewTile(d, from, bounds.second))
    }

    /** DS2 §3.8: a playback button restarts the preview from its own position
     *  (an already running preview is stopped first); «Стоп» goes through
     *  [stopEditorPreview]. The clip-end fade watcher gives the «Последние 4 с»
     *  run its tile fade. */
    private fun togglePreview(fromMs: Long?, source: PreviewSource) {
        val engine = container.playbackEngine
        if (engine.isPreviewActive) {
            engine.stopPreview()
            previewPaused.value = false
            previewSource.value = null
        }
        playPreview(fromMs, source)
    }

    /** DS2 §3.8 / UX8 §2: stop the editor transport; the journal records the
     *  editor playback state going back to IDLE (the machine check reads it).
     *  UX8 §2 (owner scenario step 3): «Стоп» stops ANY sound playing right
     *  now — a grid-started clip included — not just the editor preview. */
    private fun stopEditorPreview() {
        Diagnostics.log("ux8 editor Stop pressed")
        container.playbackEngine.stopActiveSound()
        previewPaused.value = false
        previewSource.value = null
        previewWindowMs = null
        Diagnostics.log("editor preview state -> IDLE")
    }

    private fun onWaveformAction(action: WaveformAction) {
        val d = draft.value
        when (action) {
            is WaveformAction.DragHandle -> {
                // The draft bounds stay the single source: the handle writes them,
                // the canvas reads them back (U2: one source of truth).
                draft.value = when (action.handle) {
                    WaveformHandle.START -> d.copy(startMs = action.ms)
                    WaveformHandle.END -> d.copy(endMs = action.ms)
                }
                markPersist(TileField.BOUNDS)
            }

            is WaveformAction.DragPlayhead -> playheadMs.value = action.ms

            is WaveformAction.Nudge -> {
                val bounds = clipBounds(d) ?: return
                val step = Tunables.waveformSnapMs.toLong() * action.steps
                draft.value = when (action.handle) {
                    WaveformHandle.START -> d.copy(
                        startMs = WaveformGeometry.clampStart(
                            bounds.first + step, bounds.second, d.audioDurationMs,
                        ),
                    )

                    WaveformHandle.END -> d.copy(
                        endMs = WaveformGeometry.clampEnd(
                            bounds.second + step, bounds.first, d.audioDurationMs,
                        ),
                    )
                }
                markPersist(TileField.BOUNDS)
            }

            // DS2 §3.8: the three playback buttons restart the preview from
            // their own position; «Стоп» stops, «Сбросить» asks first.
            WaveformAction.PlayFromStart -> togglePreview(clipBounds(d)?.first, PreviewSource.FROM_START)

            WaveformAction.PlayFromPointer -> togglePreview(playheadMs.value, PreviewSource.FROM_POINTER)

            WaveformAction.PlayLast4s -> clipBounds(d)?.let { bounds ->
                togglePreview(
                    maxOf(bounds.first, bounds.second - Tunables.playLast4sMs),
                    PreviewSource.LAST4,
                )
            }

            WaveformAction.StopPreview -> stopEditorPreview()

            WaveformAction.ResetClip -> resetConfirmVisible.value = true

            // UX12 §1: the «^» buttons — the boundary jumps to the quantized
            // playback position (the same tenths grid the labels display).
            // Sound is NOT interrupted; the order guard (minClipMs) keeps the
            // clip valid even if the position sits beyond the other bound.
            WaveformAction.SetStartToPosition -> {
                val bounds = clipBounds(d) ?: return
                val pos = TimeCode(playheadMs.value).quantizedMs()
                draft.value = d.copy(
                    startMs = WaveformGeometry.clampStart(
                        pos, bounds.second, d.audioDurationMs,
                    ),
                )
                markPersist(TileField.BOUNDS)
                Diagnostics.log(
                    "ux12 set start to position pos=$pos" +
                        " start=${draft.value.startMs} end=${draft.value.endMs}",
                )
            }

            WaveformAction.SetEndToPosition -> {
                val bounds = clipBounds(d) ?: return
                val pos = TimeCode(playheadMs.value).quantizedMs()
                draft.value = d.copy(
                    endMs = WaveformGeometry.clampEnd(
                        pos, bounds.first, d.audioDurationMs,
                    ),
                )
                markPersist(TileField.BOUNDS)
                Diagnostics.log(
                    "ux12 set end to position pos=$pos" +
                        " start=${draft.value.startMs} end=${draft.value.endMs}",
                )
            }
        }
    }

    /** DS2 §3.8: apply the confirmed reset — Start = 0, End = track end. */
    private fun applyResetBounds() {
        val d = draft.value
        val duration = d.audioDurationMs ?: return
        draft.value = d.copy(startMs = 0L, endMs = duration)
        playheadMs.value = 0L
        markPersist(TileField.BOUNDS)
    }

    /** The waveform block state for the UI, or null without a usable track. */
    private fun waveformUi(d: EditorDraft): WaveformUi? {
        val duration = d.audioDurationMs ?: return null
        val bounds = clipBounds(d) ?: return null
        return WaveformUi(
            peaks = peaks.value,
            loading = peaksLoading.value,
            durationMs = duration,
            startMs = bounds.first,
            endMs = bounds.second,
            playheadMs = playheadMs.value,
            previewPlaying = container.playbackEngine.isPreviewActive && !previewPaused.value,
        )
    }

    // --- Photo (3.3.1, 4.4) -------------------------------------------------

    private fun takePhoto() {
        val dir = File(cacheDir, "camera").apply { mkdirs() }
        val file = File(dir, "photo_${System.currentTimeMillis()}.jpg")
        val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
        cameraTempUri = uri
        takePhotoLauncher.launch(uri)
    }

    private fun chooseFromGallery() {
        pickMediaLauncher.launch(
            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
        )
    }

    private fun removePhoto() {
        container.photoImporter.deletePhoto(draft.value.photoRelPath)
        draft.value = draft.value.copy(photoRelPath = null)
        markPersist(TileField.PHOTO)
    }

    private fun importPhoto(uri: Uri, isCamera: Boolean) {
        scope.launch {
            val temp = if (isCamera) cameraTempUri else null
            val rel = container.photoImporter.import(uri, tileId, temp)
            if (rel != null) {
                container.photoImporter.deletePhoto(draft.value.photoRelPath)
                draft.value = draft.value.copy(photoRelPath = rel)
                markPersist(TileField.PHOTO)
                // WP4 §2.2: the crop screen opens right after the import.
                launchCrop(rel)
            } else {
                Log.w(TAG, "photo import failed for tile=$tileId")
            }
        }
    }

    /** WP4 §2.2: open the full-screen crop screen for [photoRel] through the
     *  registered launcher so the framed transform comes back as a result. */
    private fun launchCrop(photoRel: String) {
        cropLauncher.launch(
            PhotoCropActivity.intent(
                this,
                photoRel,
                draft.value.photoTransform,
                cropFrameAspect.value,
            ),
        )
    }

    // --- Audio (3.3.5, UX2 §3.6) ---------------------------------------------

    /**
     * WP4 §3 (S20+ 2026-12-10): on API 33+ the picker hands back MediaStore
     * audio URIs whose delegated opens deny the read probe without
     * READ_MEDIA_AUDIO, so the runtime permission is requested at the moment the
     * owner asks for a track (the system dialog is the grant). On API < 33 the
     * SAF grant alone covers the open, so the picker opens directly.
     */
    private fun chooseTrack() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.READ_MEDIA_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            audioPermissionLauncher.launch(Manifest.permission.READ_MEDIA_AUDIO)
        } else {
            launchAudioPicker()
        }
    }

    private fun launchAudioPicker() {
        pickAudioLauncher.launch(
            Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "audio/*"
            },
        )
    }

    /**
     * WP4 §3.4: bind the picked URI. A memorized tree covering the file binds
     * silently through it; otherwise a [SecurityException] from the bind probes
     * raises the owner's decision dialog instead of a silent «no wave» tile.
     */
    internal fun bindAudio(uri: Uri) {
        scope.launch {
            var denied: SecurityException? = null
            val bind: AudioBind? = withContext(Dispatchers.IO) {
                try {
                    val tree = treeAccess.memorizedTreeFor(uri)
                    if (tree != null) treeAccess.bindViaTree(uri, tree)
                    else container.audioImporter.bind(uri)
                } catch (e: SecurityException) {
                    // Already journaled by the probes/take — the dialog decides.
                    denied = e
                    null
                }
            }
            // WP5 §1.1: the show/skip decision goes to the journal with its reason.
            if (bind != null) {
                Diagnostics.accessDialogDecision("bind", false, uri, null)
                applyBind(bind)
            } else {
                Diagnostics.accessDialogDecision("bind", true, uri, denied)
                pendingAccessUri = uri
                accessDenied.value = uri
            }
        }
    }

    private fun applyBind(bind: AudioBind) {
        val oldUri = draft.value.audioUri
        val changed = oldUri != bind.uri
        draft.value = draft.value.copy(
            audioUri = bind.uri,
            audioDisplayName = bind.displayName,
            audioDurationMs = bind.durationMs,
            // A different file invalidates the old clip bounds (whole file now).
            startMs = if (changed) 0L else draft.value.startMs,
            endMs = if (changed) bind.durationMs else draft.value.endMs,
        )
        playheadMs.value = 0L
        loadWaveform(bind.uri)
        markPersist(TileField.AUDIO)
        // Free the old grant once no tile references it (3.3.6).
        if (oldUri != null && changed &&
            allTiles.value.none { it.id != tileId && it.audioUri == oldUri }
        ) {
            container.audioImporter.release(oldUri)
        }
    }

    /** WP4 §3.4: the tree-picker result — grant + memorize, then bind via the tree. */
    internal fun onTreePicked(tree: Uri?) {
        val pending = pendingAccessUri
        pendingAccessUri = null
        accessDenied.value = null
        if (pending == null) return
        scope.launch {
            val bind =
                if (tree != null && treeAccess.grantTree(tree)) {
                    try {
                        treeAccess.bindViaTree(pending, tree)
                    } catch (e: SecurityException) {
                        // WP4 §3.4 (S20+ 2026-12-10): the tree grant is taken and
                        // persisted, but the provider still denies the probe
                        // (Samsung delegates media opens to MediaStore) — the tile
                        // stays without a track instead of a FATAL crash.
                        Diagnostics.accessDialogDecision("tree-bind", true, pending, e)
                        null
                    }
                } else {
                    null
                }
            // «Отмена» or a folder without the file: the tile stays without a track.
            if (bind != null) applyBind(bind) else clearTrackAfterDenied()
        }
    }

    /** WP4 §3.4 «Отмена»: the tile stays without a track + the reason message. */
    internal fun onAccessDeniedCancel() {
        pendingAccessUri = null
        accessDenied.value = null
        clearTrackAfterDenied()
    }

    private fun clearTrackAfterDenied() {
        draft.value = draft.value.copy(
            audioUri = null,
            audioDisplayName = null,
            audioDurationMs = null,
            startMs = null,
            endMs = null,
        )
        playheadMs.value = 0L
        loadWaveform(null)
        markPersist(TileField.AUDIO)
        Toast.makeText(this, getString(R.string.track_not_bound_toast), Toast.LENGTH_SHORT).show()
    }
}