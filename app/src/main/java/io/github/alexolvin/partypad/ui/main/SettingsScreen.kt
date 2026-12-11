package io.github.alexolvin.partypad.ui.main

import android.app.Activity
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.mikepenz.aboutlibraries.ui.compose.LibraryDefaults
import com.mikepenz.aboutlibraries.ui.compose.android.produceLibraries
import com.mikepenz.aboutlibraries.ui.compose.m3.LibrariesContainer
import com.mikepenz.aboutlibraries.ui.compose.m3.style.m3VariantColors
import io.github.alexolvin.partypad.AppContainer
import io.github.alexolvin.partypad.BuildConfig
import io.github.alexolvin.partypad.DiagnosticsUiProvider
import io.github.alexolvin.partypad.R
import io.github.alexolvin.partypad.backup.PpadBackup
import io.github.alexolvin.partypad.backup.PpadErrorKind
import io.github.alexolvin.partypad.backup.PpadException
import io.github.alexolvin.partypad.billing.TipsOutcome
import io.github.alexolvin.partypad.billing.TipsRepository
import io.github.alexolvin.partypad.config.BackgroundChoice
import io.github.alexolvin.partypad.config.ThemeMode
import io.github.alexolvin.partypad.config.ThemeTokens
import io.github.alexolvin.partypad.config.Tunables
import io.github.alexolvin.partypad.domain.GridShrinker
import io.github.alexolvin.partypad.domain.Tile
import io.github.alexolvin.partypad.ui.theme.LocalPalette
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.launch

/**
 * The settings screen (TZ §3.4, §7 P7). Everything the TZ lists lives here:
 * grid size steppers (3.4.1), tips (3.4.4), per-app language (3.4.5, API < 33
 * only — 33+ is system-driven), privacy policy (3.4.6), open-source licenses
 * (3.4.7) and the version (3.4.8). The global fade-out duration and the P5
 * loudness gain moved to the per-tile parameters (UX3 §1) and are gone from
 * here.
 *
 * Tips and licenses are sub-routes of this screen (a state, not a nav graph);
 * the hardware back key unwinds one level at a time. Every control is a `Text`
 * node or a standard M3 control so the e2e driver can locate it in a `ui_dump`
 * without Compose test tags (T-P4-4/5, T-P7-1/2/4/6/7). All numbers come from
 * [Tunables] / [ThemeTokens] (gate G1); no literal lives in this file.
 */
@Composable
fun SettingsScreen(
    container: AppContainer,
    bgColor: String?,
    onBack: () -> Unit,
) {
    var route by remember { mutableStateOf(SettingsRoute.MAIN) }
    // Unwind one level per back press: sub-route -> main list -> grid (3.4).
    BackHandler {
        when (route) {
            SettingsRoute.MAIN -> onBack()
            SettingsRoute.TIPS, SettingsRoute.LIBRARIES -> route = SettingsRoute.MAIN
        }
    }
    when (route) {
        SettingsRoute.MAIN -> SettingsMain(
            container = container,
            bgColor = bgColor,
            onExit = onBack,
            onNavigate = { route = it },
        )
        SettingsRoute.TIPS -> TipsScreen(
            repository = container.tipsRepository,
            onBack = { route = SettingsRoute.MAIN },
        )
        SettingsRoute.LIBRARIES -> LibrariesScreen(onBack = { route = SettingsRoute.MAIN })
    }
}

private enum class SettingsRoute { MAIN, TIPS, LIBRARIES }

// ---- Main list (3.4.1..3.4.8) ------------------------------------------------

@Composable
private fun SettingsMain(
    container: AppContainer,
    bgColor: String?,
    onExit: () -> Unit,
    onNavigate: (SettingsRoute) -> Unit,
) {
    val context = LocalContext.current
    val settings = container.settings
    val scope = rememberCoroutineScope()
    val gridLong by settings.gridLong.collectAsState(initial = Tunables.gridLongDefault)
    val gridShort by settings.gridShort.collectAsState(initial = Tunables.gridShortDefault)
    // DS3 §2.4: the picked screen background swatch (null/unknown == auto).
    val bgChoice = BackgroundChoice.fromKey(bgColor)
    val themeTag by settings.themeMode.collectAsState(initial = null)
    val themeMode = ThemeMode.fromTag(themeTag)

    // REL1 §1: grid shrink — the pending confirm dialog (§1.2), the request
    // held while «Сохранить копию» runs, and the export error inside it.
    var shrinkRequest by remember { mutableStateOf<GridShrinkRequest?>(null) }
    var shrinkSavedRequest by remember { mutableStateOf<GridShrinkRequest?>(null) }
    var shrinkExportError by remember { mutableStateOf<String?>(null) }
    val errorTexts = ppadErrorTexts()

    fun requestGridShrink(newLong: Int, newShort: Int) {
        scope.launch {
            val plan = GridShrinker.plan(container.tileRepository.loadAll(), newLong * newShort)
            if (!plan.hasDeletions) {
                // §1.1/§1.4: every data tile fits — the moves go in one Room
                // transaction first, the size after, so a failed write leaves
                // the grid untouched.
                container.tileRepository.replaceAll(plan.tiles)
                settings.setGridLong(newLong)
                settings.setGridShort(newShort)
            } else {
                // §1.2: data tiles do not fit — confirm before deleting them.
                shrinkExportError = null
                shrinkRequest = GridShrinkRequest(newLong, newShort, plan)
            }
        }
    }

    // §1.2 «Сохранить копию»: the dialog closes for the picker and comes back
    // after the export (success or error) — the same dialog, §1.2.
    val shrinkExportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(BACKUP_MIME),
    ) { uri ->
        val req = shrinkSavedRequest
        shrinkSavedRequest = null
        if (uri == null) {
            shrinkRequest = req
            return@rememberLauncherForActivityResult
        }
        scope.launch {
            try {
                container.ppadBackup.exportTo(uri) { _, _ -> }
                shrinkExportError = null
            } catch (e: PpadException) {
                shrinkExportError = errorTexts[e.kind]
            }
            shrinkRequest = req
        }
    }

    Box(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(ThemeTokens.screenPaddingDp)
                .verticalScroll(rememberScrollState()),
        ) {
            SettingsHeader(stringResource(R.string.settings_title), onExit)
            Spacer(Modifier.height(ThemeTokens.editorSectionGapDp))
            // 3.4.1: grid size — long side 3..7, short side 1..4.
            StepperRow(
                label = stringResource(R.string.settings_grid_long),
                value = gridLong.toString(),
                minusEnabled = gridLong > Tunables.gridLongMin,
                plusEnabled = gridLong < Tunables.gridLongMax,
                minusTag = "stepper_long_minus",
                plusTag = "stepper_long_plus",
                onMinus = {
                    // REL1 §1: a smaller grid moves the data tiles first.
                    requestGridShrink(
                        (gridLong - 1).coerceIn(Tunables.gridLongMin, Tunables.gridLongMax),
                        gridShort,
                    )
                },
                onPlus = {
                    scope.launch {
                        settings.setGridLong((gridLong + 1).coerceIn(Tunables.gridLongMin, Tunables.gridLongMax))
                    }
                },
            )
            StepperRow(
                label = stringResource(R.string.settings_grid_short),
                value = gridShort.toString(),
                minusEnabled = gridShort > Tunables.gridShortMin,
                plusEnabled = gridShort < Tunables.gridShortMax,
                minusTag = "stepper_short_minus",
                plusTag = "stepper_short_plus",
                onMinus = {
                    // REL1 §1: a smaller grid moves the data tiles first.
                    requestGridShrink(
                        gridLong,
                        (gridShort - 1).coerceIn(Tunables.gridShortMin, Tunables.gridShortMax),
                    )
                },
                onPlus = {
                    scope.launch {
                        settings.setGridShort((gridShort + 1).coerceIn(Tunables.gridShortMin, Tunables.gridShortMax))
                    }
                },
            )
            Spacer(Modifier.height(ThemeTokens.editorSectionGapDp))
            // U1: «Тема» — System (default) / Light / Dark; applies immediately.
            Text(
                text = stringResource(R.string.settings_theme),
                color = MaterialTheme.colorScheme.primary,
            )
            Spacer(Modifier.height(ThemeTokens.editorChipPadDp))
            Row(horizontalArrangement = Arrangement.spacedBy(ThemeTokens.editorChipPadDp)) {
                ThemeOption(
                    label = stringResource(R.string.settings_theme_system),
                    selected = themeMode == ThemeMode.SYSTEM,
                    onClick = { scope.launch { settings.setThemeMode(ThemeMode.SYSTEM.tag) } },
                )
                ThemeOption(
                    label = stringResource(R.string.settings_theme_light),
                    selected = themeMode == ThemeMode.LIGHT,
                    onClick = { scope.launch { settings.setThemeMode(ThemeMode.LIGHT.tag) } },
                )
                ThemeOption(
                    label = stringResource(R.string.settings_theme_dark),
                    selected = themeMode == ThemeMode.DARK,
                    onClick = { scope.launch { settings.setThemeMode(ThemeMode.DARK.tag) } },
                )
            }
            Spacer(Modifier.height(ThemeTokens.editorSectionGapDp))
            // DS3 §2.4: «Фон экрана» — eight swatches, the picked one checked.
            Text(
                text = stringResource(R.string.settings_bg_title),
                color = MaterialTheme.colorScheme.primary,
            )
            Spacer(Modifier.height(ThemeTokens.editorChipPadDp))
            Column(
                verticalArrangement = Arrangement.spacedBy(ThemeTokens.editorChipPadDp),
            ) {
                BackgroundChoice.ALL.chunked(ThemeTokens.settingsBgSwatchColumns).forEach { row ->
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(ThemeTokens.editorChipPadDp),
                    ) {
                        row.forEach { choice ->
                            BackgroundSwatch(
                                choice = choice,
                                selected = bgChoice == choice,
                                onClick = {
                                    scope.launch { settings.setBgColor(choice.key) }
                                },
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(ThemeTokens.editorSectionGapDp))
            // 3.4.4 / 3.4.7 / 3.4.6: sub-routes and the external privacy link.
            EntryRow(stringResource(R.string.settings_tips)) { onNavigate(SettingsRoute.TIPS) }
            EntryRow(stringResource(R.string.settings_licenses)) { onNavigate(SettingsRoute.LIBRARIES) }
            EntryRow(stringResource(R.string.settings_privacy)) {
                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(Tunables.privacyPolicyUrl)))
            }
            Spacer(Modifier.height(ThemeTokens.editorSectionGapDp))
            // UX3 §2.1: «Резервная копия» — .ppad export/import.
            BackupSection(backup = container.ppadBackup)
            // UX4 §3.1: «Диагностика» — debug + preview only; the hook stays
            // null in release, so the section is absent there (gate G6).
            DiagnosticsUiProvider.section?.let { section ->
                Spacer(Modifier.height(ThemeTokens.editorSectionGapDp))
                section()
            }
            // WP4 §1.2: «Ориентация» debug section — debug build only, the hook
            // stays null in preview/release (gate G6).
            OrientationDebugUiProvider.section?.let { section ->
                Spacer(Modifier.height(ThemeTokens.editorSectionGapDp))
                section()
            }
            Spacer(Modifier.height(ThemeTokens.editorSectionGapDp))
            // 3.4.8: version.
            Row(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = stringResource(R.string.settings_version),
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = BuildConfig.VERSION_NAME,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
        }

        // REL1 §1.2: the shrink confirmation — «Отмена» keeps the size,
        // «Сохранить копию» exports first, «Удалить и уменьшить» applies.
        shrinkRequest?.let { req ->
            GridShrinkConfirmDialog(
                deleted = req.plan.deleted,
                exportError = shrinkExportError,
                onDismiss = {
                    shrinkRequest = null
                    shrinkExportError = null
                },
                onSaveCopy = {
                    shrinkSavedRequest = req
                    shrinkRequest = null
                    shrinkExportLauncher.launch(
                        "PartyPad-" + LocalDateTime.now().format(EXPORT_NAME_FORMAT) + ".ppad",
                    )
                },
                onConfirmDelete = {
                    shrinkRequest = null
                    shrinkExportError = null
                    scope.launch {
                        // §1.4: one Room transaction for the tiles; the size
                        // follows, so a failed write leaves the grid untouched.
                        container.tileRepository.replaceAll(req.plan.tiles)
                        settings.setGridLong(req.newLong)
                        settings.setGridShort(req.newShort)
                    }
                },
            )
        }
    }
}

/** REL1 §1: a pending grid shrink — the new size and the computed plan. */
internal data class GridShrinkRequest(
    val newLong: Int,
    val newShort: Int,
    val plan: GridShrinker.Plan,
)

/**
 * REL1 §1.2: the shrink confirmation — «При уменьшении сетки будут удалены K
 * плиток с данными: №… (имена). Продолжить?» with the three actions: «Отмена»
 * (the size stays), «Сохранить копию» (export `.ppad`, then this dialog
 * again) and «Удалить и уменьшить» (apply the plan). [deleted] carries the
 * overflow tiles in ascending number order; [exportError] shows a failed
 * «Сохранить копию» inside the dialog.
 */
@Composable
internal fun GridShrinkConfirmDialog(
    deleted: List<Tile>,
    exportError: String?,
    onDismiss: () -> Unit,
    onSaveCopy: () -> Unit,
    onConfirmDelete: () -> Unit,
) {
    val res = LocalResources.current
    // The list carries the tile numbers as the grid shows them (1-based) and
    // the tile names.
    val list = deleted.joinToString(", ") { tile ->
        val number = res.getString(R.string.settings_grid_shrink_tile_number, tile.position + 1)
        if (tile.name.isNotEmpty()) "$number (${tile.name})" else number
    }
    val message = res.getQuantityString(
        R.plurals.settings_grid_shrink_warning,
        deleted.size,
        deleted.size,
        list,
    )
    AlertDialog(
        onDismissRequest = onDismiss,
        text = {
            Column {
                Text(
                    text = message,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.testTag("shrink_dialog_message"),
                )
                if (exportError != null) {
                    Spacer(Modifier.height(ThemeTokens.editorChipPadDp))
                    Text(text = exportError, color = MaterialTheme.colorScheme.error)
                }
                Spacer(Modifier.height(ThemeTokens.editorChipPadDp))
                TextButton(
                    onClick = onSaveCopy,
                    modifier = Modifier.testTag("shrink_dialog_save_copy"),
                ) {
                    Text(stringResource(R.string.settings_grid_shrink_save_copy))
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = onConfirmDelete,
                modifier = Modifier.testTag("shrink_dialog_delete"),
            ) {
                Text(stringResource(R.string.settings_grid_shrink_delete))
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("shrink_dialog_cancel"),
            ) {
                Text(stringResource(R.string.settings_backup_confirm_cancel))
            }
        },
    )
}

// ---- Backup .ppad (UX3 §2.1) ---------------------------------------------------

/** §2.2: the export document MIME and the suggested-name date format. */
private const val BACKUP_MIME = "application/octet-stream"
private const val BACKUP_MIME_ANY = "*/*"
private val EXPORT_NAME_FORMAT = DateTimeFormatter.ofPattern("yyyyMMdd-HHmm")

/**
 * The typed `.ppad` rejection texts (UX3 §2.3 / REL1 §1.2), captured once per
 * composition — stringResource is composable-only, and the map is read from
 * inside coroutines below.
 */
@Composable
private fun ppadErrorTexts(): Map<PpadErrorKind, String> = mapOf(
    PpadErrorKind.INVALID_ARCHIVE to stringResource(R.string.settings_backup_error_invalid),
    PpadErrorKind.NEWER_VERSION to stringResource(R.string.settings_backup_error_newer),
    PpadErrorKind.TOO_LARGE to stringResource(R.string.settings_backup_error_too_large),
    PpadErrorKind.IO_FAILED to stringResource(R.string.settings_backup_error_io),
)

/**
 * The «Резервная копия» section (UX3 §2): export writes one `.ppad` document
 * (ACTION_CREATE_DOCUMENT in a coroutine with a progress indicator, §2.2);
 * import asks for a document (ACTION_OPEN_DOCUMENT), confirms «Текущие плитки
 * и настройки будут заменены» and only then applies the archive (§2.3). The
 * result and every typed rejection ([PpadErrorKind]) land in [message]; the
 * action labels dim while an operation is in flight.
 */
@Composable
private fun BackupSection(backup: PpadBackup) {
    val scope = rememberCoroutineScope()
    // null = idle; a pair = export in flight (tiles done of tiles total).
    var progress by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var importing by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var messageIsError by remember { mutableStateOf(false) }
    var pendingImport by remember { mutableStateOf<Uri?>(null) }
    val busy = progress != null || importing

    // Captured outside the coroutines below: stringResource is composable-only.
    // UX4 §4.1: the result lines are plurals — quantity picked from the count.
    // LocalResources (not LocalContext.resources) is configuration-aware: a
    // locale change recomposes the holder instead of leaving a stale Resources.
    val res = LocalResources.current
    val errorTexts = ppadErrorTexts()

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(BACKUP_MIME),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            message = null
            progress = 0 to Tunables.totalTiles
            try {
                val outcome = backup.exportTo(uri) { done, total -> progress = done to total }
                message = res.getQuantityString(
                    R.plurals.settings_backup_export_result,
                    outcome.exportedTiles,
                    outcome.exportedTiles,
                    outcome.missingTracks,
                )
                messageIsError = false
            } catch (e: PpadException) {
                message = errorTexts[e.kind]
                messageIsError = true
            } finally {
                progress = null
            }
        }
    }
    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) pendingImport = uri
    }

    Column {
        Text(
            text = stringResource(R.string.settings_backup),
            color = MaterialTheme.colorScheme.primary,
        )
        Spacer(Modifier.height(ThemeTokens.editorChipPadDp))
        Row(horizontalArrangement = Arrangement.spacedBy(ThemeTokens.editorChipPadDp)) {
            BackupAction(
                label = stringResource(R.string.settings_backup_export),
                enabled = !busy,
                onClick = {
                    exportLauncher.launch(
                        "PartyPad-" + LocalDateTime.now().format(EXPORT_NAME_FORMAT) + ".ppad",
                    )
                },
            )
            BackupAction(
                label = stringResource(R.string.settings_backup_import),
                enabled = !busy,
                onClick = { importLauncher.launch(arrayOf(BACKUP_MIME_ANY)) },
            )
        }
        val current = progress
        if (current != null) {
            Spacer(Modifier.height(ThemeTokens.editorChipPadDp))
            LinearProgressIndicator(
                progress = { current.first.toFloat() / current.second.toFloat() },
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(ThemeTokens.editorChipPadDp))
            Text(
                text = stringResource(R.string.settings_backup_exporting).format(current.first, current.second),
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
        if (importing) {
            Spacer(Modifier.height(ThemeTokens.editorChipPadDp))
            Text(
                text = stringResource(R.string.settings_backup_importing),
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
        val currentMessage = message
        if (currentMessage != null) {
            Spacer(Modifier.height(ThemeTokens.editorChipPadDp))
            Text(
                text = currentMessage,
                color = if (messageIsError) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.primary
                },
            )
        }
    }

    // §2.3: the replace confirmation — the archive is applied only after «Заменить».
    pendingImport?.let { uri ->
        AlertDialog(
            onDismissRequest = { pendingImport = null },
            text = { Text(stringResource(R.string.settings_backup_confirm)) },
            confirmButton = {
                TextButton(onClick = {
                    pendingImport = null
                    importing = true
                    scope.launch {
                        message = null
                        try {
                            val rows = backup.importFrom(uri)
                            message = res.getQuantityString(R.plurals.settings_backup_import_result, rows, rows)
                            messageIsError = false
                        } catch (e: PpadException) {
                            message = errorTexts[e.kind]
                            messageIsError = true
                        } finally {
                            importing = false
                        }
                    }
                }) { Text(stringResource(R.string.settings_backup_confirm_replace)) }
            },
            dismissButton = {
                TextButton(onClick = { pendingImport = null }) {
                    Text(stringResource(R.string.settings_backup_confirm_cancel))
                }
            },
        )
    }
}

/** §2.1 action label; dims (and stops taking clicks) while an operation runs. */
@Composable
private fun BackupAction(label: String, enabled: Boolean, onClick: () -> Unit) {
    Text(
        text = label,
        color = if (enabled) {
            MaterialTheme.colorScheme.primary
        } else {
            MaterialTheme.colorScheme.onSurface
        },
        modifier = Modifier
            .clickable(enabled = enabled, onClick = onClick)
            .padding(ThemeTokens.settingsButtonPaddingDp),
    )
}

// ---- Tips sub-route (3.4.4) ---------------------------------------------------

/**
 * The three consumable tips (prices come from ProductDetails, never hardcoded).
 * When Play Billing cannot serve this install (sideload, no Play, no account,
 * items gone — T-P7-4) the rows stay visible but disabled with an explanation.
 */
@Composable
private fun TipsScreen(repository: TipsRepository, onBack: () -> Unit) {
    val context = LocalContext.current
    val activity = context as? Activity
    val state by repository.state.collectAsState()
    LaunchedEffect(Unit) { repository.connect() }

    val productsReady = state.connected && state.products.isNotEmpty()
    val outcomeMessage = when (state.outcome) {
        TipsOutcome.SUCCESS -> stringResource(R.string.settings_tips_thanks)
        TipsOutcome.ITEM_PROBLEM -> stringResource(R.string.settings_tips_item_problem)
        TipsOutcome.FATAL_ERROR -> stringResource(R.string.settings_tips_error)
        // CANCELED stays idle (no message); UNAVAILABLE is covered by the banner.
        TipsOutcome.CANCELED, TipsOutcome.UNAVAILABLE, null -> null
    }
    val tipNames = listOf(
        stringResource(R.string.settings_tip_small),
        stringResource(R.string.settings_tip_medium),
        stringResource(R.string.settings_tip_large),
    )

    Box(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(ThemeTokens.screenPaddingDp)
                .verticalScroll(rememberScrollState()),
        ) {
            SettingsHeader(stringResource(R.string.settings_tips), onBack)
            Spacer(Modifier.height(ThemeTokens.editorSectionGapDp))
            if (!productsReady) {
                Text(
                    text = stringResource(R.string.settings_tips_unavailable),
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(Modifier.height(ThemeTokens.editorChipPadDp))
            }
            outcomeMessage?.let {
                Text(text = it, color = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.height(ThemeTokens.editorChipPadDp))
            }
            // U1 item 3 (addendum UX1, owner decision 2026-12-05): when billing
            // cannot serve this install, show ONLY the explanation — the «— —»
            // disabled rows are gone (e2e T-P7-4 updated to expect 0 rows).
            if (productsReady) {
                Tunables.tipProductIds.forEachIndexed { index, productId ->
                    val product = state.products.firstOrNull { it.productId == productId }
                    val price = product?.priceLabel?.takeIf { it.isNotBlank() }
                        ?: stringResource(R.string.settings_tip_no_price)
                    val enabled = activity != null
                    Text(
                        text = stringResource(R.string.settings_tip_row, tipNames[index], price),
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                activity?.let { repository.purchase(it, productId) }
                            }
                            .padding(vertical = ThemeTokens.settingsButtonPaddingDp),
                    )
                }
            }
        }
    }
}

// ---- Licenses sub-route (3.4.7) ------------------------------------------------

/** AboutLibraries M3 list over the plugin-generated `R.raw.aboutlibraries`. */
@Composable
private fun LibrariesScreen(onBack: () -> Unit) {
    // produceLibraries reads the raw JSON off the main thread; null until loaded.
    val libs by produceLibraries(R.raw.aboutlibraries)
    val palette = LocalPalette.current
    Box(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Column(modifier = Modifier.fillMaxSize()) {
            Box(modifier = Modifier.padding(ThemeTokens.screenPaddingDp)) {
                SettingsHeader(stringResource(R.string.settings_licenses), onBack)
            }
            if (libs == null) {
                Text(
                    text = stringResource(R.string.settings_licenses_loading),
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(horizontal = ThemeTokens.screenPaddingDp),
                )
            } else {
                LibrariesContainer(
                    libraries = libs,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = ThemeTokens.screenPaddingDp),
                    // U1-2: the default (Traditional) row draws the license chip
                    // from VariantColors.licenseBadgeContainer/Content, falling
                    // back to a per-license hue (2.04:1 on dark) when Unspecified.
                    // Pin the chip to the palette primary/onPrimary pair instead.
                    variantColors = LibraryDefaults.m3VariantColors(
                        licenseBadgeContainer = palette.licenseBadgeContainer,
                        licenseBadgeContent = palette.licenseBadgeContent,
                    ),
                )
            }
        }
    }
}

// ---- Shared controls ------------------------------------------------------------

@Composable
private fun SettingsHeader(title: String, onBack: () -> Unit) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onBack) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = stringResource(R.string.settings_back),
                tint = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.size(ThemeTokens.settingsButtonSizeDp),
            )
        }
        Spacer(Modifier.width(ThemeTokens.settingsButtonPaddingDp))
        Text(text = title, color = MaterialTheme.colorScheme.onSurface)
    }
}

/** Label + `−` + value + `+` on one row; the buttons dim when clamped at a bound. */
@Composable
private fun StepperRow(
    label: String,
    value: String,
    minusEnabled: Boolean,
    plusEnabled: Boolean,
    minusTag: String,
    plusTag: String,
    onMinus: () -> Unit,
    onPlus: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.weight(1f),
        )
        StepButton(stringResource(R.string.settings_step_minus), minusEnabled, minusTag, onMinus)
        Spacer(Modifier.width(ThemeTokens.editorChipPadDp))
        Text(text = value, color = MaterialTheme.colorScheme.onSurface)
        Spacer(Modifier.width(ThemeTokens.editorChipPadDp))
        StepButton(stringResource(R.string.settings_step_plus), plusEnabled, plusTag, onPlus)
    }
}

@Composable
private fun StepButton(text: String, enabled: Boolean, tag: String, onClick: () -> Unit) {
    Text(
        text = text,
        color = if (enabled) {
            MaterialTheme.colorScheme.primary
        } else {
            MaterialTheme.colorScheme.onSurface
        },
        modifier = Modifier
            .testTag(tag)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(ThemeTokens.settingsButtonPaddingDp),
    )
}

@Composable
private fun EntryRow(label: String, onClick: () -> Unit) {
    Text(
        text = label,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = ThemeTokens.settingsButtonPaddingDp),
    )
}

@Composable
private fun ThemeOption(label: String, selected: Boolean, onClick: () -> Unit) {
    Text(
        text = label,
        color = if (selected) {
            MaterialTheme.colorScheme.primary
        } else {
            MaterialTheme.colorScheme.onSurface
        },
        modifier = Modifier
            .clickable(onClick = onClick)
            .padding(ThemeTokens.settingsButtonPaddingDp),
    )
}
/**
 * One [BackgroundChoice] swatch (DS3 §2.4): a clipped circle painted with the
 * resolved pair (auto shows the theme gradient), a thin border so light
 * swatches stay visible on a light screen, and the check mark on the picked
 * one, tinted by contrast against the swatch itself.
 */
@Composable
private fun BackgroundSwatch(
    choice: BackgroundChoice,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val palette = LocalPalette.current
    val (top, bottom) = choice.backgroundPair(palette)
    val cdText = stringResource(cdRes(choice))
    Box(
        modifier = Modifier
            .testTag("sw_bg_" + choice.key)
            .size(ThemeTokens.settingsBgSwatchDp)
            .clip(CircleShape)
            .background(Brush.verticalGradient(listOf(top, bottom)))
            .border(
                width = ThemeTokens.settingsBgSwatchBorderDp,
                color = MaterialTheme.colorScheme.onSurface.copy(
                    alpha = ThemeTokens.settingsBgBorderAlpha,
                ),
                shape = CircleShape,
            )
            .clickable(onClick = onClick)
            .semantics {
                contentDescription = cdText
            },
        contentAlignment = Alignment.Center,
    ) {
        if (selected) {
            Icon(
                imageVector = Icons.Filled.Check,
                contentDescription = null,
                tint = choice.foreground(top, bottom, androidx.compose.ui.graphics.Color.Black),
                modifier = Modifier.size(ThemeTokens.settingsBgCheckDp),
            )
        }
    }
}

/** Content-description resource of one [BackgroundChoice] (DS3 §2.4). */
private fun cdRes(choice: BackgroundChoice): Int = when (choice) {
    BackgroundChoice.AUTO -> R.string.settings_bg_cd_auto
    BackgroundChoice.WHITE -> R.string.settings_bg_cd_white
    BackgroundChoice.SAND -> R.string.settings_bg_cd_sand
    BackgroundChoice.SKY -> R.string.settings_bg_cd_sky
    BackgroundChoice.GRAPHITE -> R.string.settings_bg_cd_graphite
    BackgroundChoice.NAVY -> R.string.settings_bg_cd_navy
    BackgroundChoice.PLUM -> R.string.settings_bg_cd_plum
    BackgroundChoice.BLACK -> R.string.settings_bg_cd_black
}
