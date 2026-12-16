package io.github.alexolvin.partypad.ui.main

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Log
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Mail
import androidx.compose.material.icons.filled.PrivacyTip
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.Wallpaper
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import coil3.compose.AsyncImage
import com.mikepenz.aboutlibraries.ui.compose.LibraryDefaults
import com.mikepenz.aboutlibraries.ui.compose.android.produceLibraries
import com.mikepenz.aboutlibraries.ui.compose.m3.LibrariesContainer
import com.mikepenz.aboutlibraries.ui.compose.m3.style.m3VariantColors
import io.github.alexolvin.partypad.AppContainer
import io.github.alexolvin.partypad.BuildConfig
import io.github.alexolvin.partypad.DiagnosticsUiProvider
import io.github.alexolvin.partypad.R
import io.github.alexolvin.partypad.backup.PpadErrorKind
import io.github.alexolvin.partypad.backup.PpadException
import io.github.alexolvin.partypad.config.AppBackground
import io.github.alexolvin.partypad.config.BackgroundChoice
import io.github.alexolvin.partypad.config.StandardConstants
import io.github.alexolvin.partypad.config.ThemeMode
import io.github.alexolvin.partypad.config.ThemeTokens
import io.github.alexolvin.partypad.config.Tunables
import io.github.alexolvin.partypad.domain.GridPaging
import io.github.alexolvin.partypad.domain.GridShrinker
import io.github.alexolvin.partypad.domain.GridSpec
import io.github.alexolvin.partypad.domain.Tile
import io.github.alexolvin.partypad.media.PhotoImporter
import io.github.alexolvin.partypad.media.StorageAccess
import io.github.alexolvin.partypad.ui.common.feedbackClick
import io.github.alexolvin.partypad.ui.theme.LocalPalette
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The settings screen — DS4 §3: the sample's visual language (kept locally,
 * reference only): top bar with the back arrow and the bold
 * title over a thin line; an info card (app icon in a circle, two lines); the
 * groups with uppercase muted labels above 16 dp cards (surfaceContainer fill,
 * 1 dp outlineVariant border); 56 dp rows with a 24 dp outline icon left and the
 * muted value / chevron right; dividers indented to the text start. Content per
 * the DS4 §3 table: PartyPad info, ОФОРМЛЕНИЕ (theme sheet, background screen),
 * СЕТКА (the existing L×S steppers with the REL1 shrink dialog), ДАННЫЕ (.ppad
 * export/import), ПОДДЕРЖКА (feedback mailto, per-app language on API 33+,
 * privacy, licenses, and the debug/preview-only diagnostics rows).
 *
 * Backgrounds are a sub-route; theme and grid size are sheets of this screen
 * (states, not a nav graph); the hardware back key unwinds one level at a time.
 * Every control
 * stays a `Text` node or a standard M3 control so the e2e driver can locate it
 * in a `ui_dump` without Compose test tags (T-P4-4/5, T-P7-1/6/7). All numbers
 * come from [Tunables] / [ThemeTokens] (gate G1).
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
            SettingsRoute.BACKGROUND, SettingsRoute.LIBRARIES -> route = SettingsRoute.MAIN
        }
    }
    when (route) {
        SettingsRoute.MAIN -> SettingsMain(
            container = container,
            bgColor = bgColor,
            onExit = onBack,
            onNavigate = { route = it },
        )
        SettingsRoute.BACKGROUND -> BackgroundPickerScreen(
            container = container,
            onBack = { route = SettingsRoute.MAIN },
        )
        SettingsRoute.LIBRARIES -> LibrariesScreen(onBack = { route = SettingsRoute.MAIN })
    }
}

private enum class SettingsRoute { MAIN, BACKGROUND, LIBRARIES }

// ---- Main list (DS4 §3) -------------------------------------------------------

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
    // PGN1: the page count of the main-screen pager.
    val gridPages by settings.gridPages.collectAsState(initial = Tunables.gridPagesDefault)
    // DS4 §4: the picked background (colour or image); null/unknown == auto.
    val current = AppBackground.fromKey(bgColor)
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
            // PGN1: the capacity is the whole paged window, so a row/column
            // shrink keeps every page's data tiles.
            val capacity = GridPaging.capacity(GridSpec(newLong, newShort), gridPages)
            val plan = GridShrinker.plan(container.tileRepository.loadAll(), capacity)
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

    // DS4 §3 sheets: theme picker + grid size.
    var themeSheet by remember { mutableStateOf(false) }
    var gridSheet by remember { mutableStateOf(false) }

    // UX3 §2.1: .ppad export/import state (the ДАННЫЕ rows of the DS4 §3 table).
    val backup = container.ppadBackup
    var progress by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var importing by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var messageIsError by remember { mutableStateOf(false) }
    var pendingImport by remember { mutableStateOf<Uri?>(null) }
    val busy = progress != null || importing
    val res = LocalResources.current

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

    // UX11 §5: the uri of a NO_ACCESS-denied import — the grant action below
    // keeps it, and the resume observer retries the import once the
    // permission lands, so the owner never re-picks the file.
    var failedImportUri by remember { mutableStateOf<Uri?>(null) }

    fun runImport(uri: Uri) {
        importing = true
        scope.launch {
            message = null
            try {
                // EQ1: an old document HAS no equalizer — peek before the
                // import so the success message can say so.
                val formatVersion = backup.peekFormatVersion(uri)
                val rows = backup.importFrom(uri)
                val base = res.getQuantityString(
                    R.plurals.settings_backup_import_result,
                    rows,
                    rows,
                )
                message = if (formatVersion != null &&
                    formatVersion < Tunables.ppadEqFirstVersion
                ) {
                    base + "\n" + res.getString(R.string.settings_backup_import_pre_eq)
                } else {
                    base
                }
                messageIsError = false
                failedImportUri = null
            } catch (e: PpadException) {
                // UX11 §2: the generic message must not swallow the cause —
                // log the full chain (uri + Throwable).
                Log.e(TAG, "import failed: uri=$uri kind=${e.kind}", e)
                message = errorTexts[e.kind]
                messageIsError = true
                // UX11 §5: a denial is fixable — remember the uri while no
                // access can open it yet.
                failedImportUri = if (e.kind == PpadErrorKind.NO_ACCESS) uri else null
            } finally {
                importing = false
            }
        }
    }

    // UX11 §5: below API 30 the legacy permission covers the read, and its
    // dialog is the whole grant flow; on 30+ the all-files screen is.
    val legacyPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        val uri = failedImportUri
        if (granted && uri != null) {
            failedImportUri = null
            runImport(uri)
        }
    }

    // UX11 §5: coming back from the all-files screen with the toggle on
    // finishes the import the denial interrupted — no re-pick needed.
    LifecycleResumeEffect(failedImportUri) {
        val uri = failedImportUri
        if (uri != null && StorageAccess.isGranted(context)) {
            failedImportUri = null
            runImport(uri)
        }
        onPauseOrDispose { }
    }

    Box(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState()),
        ) {
            SettingsTopBar(stringResource(R.string.settings_title), onExit)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = ThemeTokens.screenPaddingDp),
            ) {
                Spacer(Modifier.height(ThemeTokens.settingsInfoTopGapDp))
                InfoCard()

                Spacer(Modifier.height(ThemeTokens.settingsGroupGapDp))
                GroupLabel(stringResource(R.string.settings_group_appearance))
                SettingsCard {
                    SettingsRow(
                        icon = Icons.Filled.DarkMode,
                        title = stringResource(R.string.settings_theme),
                        value = themeName(themeMode),
                        onClick = { themeSheet = true },
                        testTag = "row_theme",
                    )
                    SettingsDivider()
                    SettingsRow(
                        icon = Icons.Filled.Wallpaper,
                        title = stringResource(R.string.settings_bg_title),
                        onClick = { onNavigate(SettingsRoute.BACKGROUND) },
                        testTag = "row_background",
                        content = { BackgroundMini(current, container.photoImporter) },
                    )
                }

                Spacer(Modifier.height(ThemeTokens.settingsGroupGapDp))
                GroupLabel(stringResource(R.string.settings_group_grid))
                SettingsCard {
                    SettingsRow(
                        icon = Icons.Filled.GridView,
                        title = stringResource(R.string.settings_row_grid_size),
                        // PGN1: the page count joins the summary once it grows
                        // past one, so the row shows the whole window.
                        value = if (gridPages > 1) {
                            "$gridLong × $gridShort × $gridPages"
                        } else {
                            "$gridLong × $gridShort"
                        },
                        onClick = { gridSheet = true },
                        testTag = "row_grid_size",
                    )
                }

                Spacer(Modifier.height(ThemeTokens.settingsGroupGapDp))
                GroupLabel(stringResource(R.string.settings_group_data))
                SettingsCard {
                    SettingsRow(
                        icon = Icons.Filled.Upload,
                        title = stringResource(R.string.settings_data_export),
                        onClick = {
                            if (!busy) {
                                exportLauncher.launch(
                                    "PartyPad-" +
                                        LocalDateTime.now().format(EXPORT_NAME_FORMAT) +
                                        ".ppad",
                                )
                            }
                        },
                        testTag = "row_export",
                    )
                    SettingsDivider()
                    SettingsRow(
                        icon = Icons.Filled.Download,
                        title = stringResource(R.string.settings_data_import),
                        onClick = {
                            if (!busy) importLauncher.launch(arrayOf(BACKUP_MIME_ANY))
                        },
                        testTag = "row_import",
                    )
                }
                val currentProgress = progress
                if (currentProgress != null) {
                    Spacer(Modifier.height(ThemeTokens.editorChipPadDp))
                    LinearProgressIndicator(
                        progress = { currentProgress.first.toFloat() / currentProgress.second.toFloat() },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(ThemeTokens.editorChipPadDp))
                    Text(
                        text = stringResource(R.string.settings_backup_exporting)
                            .format(currentProgress.first, currentProgress.second),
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
                // UX11 §5: the denial has a fix — offer the grant action
                // right under the cause; the resume observer retries the
                // import once the permission lands.
                val failedUri = failedImportUri
                if (failedUri != null && !StorageAccess.isGranted(context)) {
                    Spacer(Modifier.height(ThemeTokens.editorChipPadDp))
                    TextButton(
                        onClick = {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                                context.startActivity(StorageAccess.settingsIntent(context))
                            } else {
                                legacyPermissionLauncher.launch(
                                    Manifest.permission.READ_EXTERNAL_STORAGE,
                                )
                            }
                        },
                        modifier = Modifier.testTag("backup_grant_access"),
                    ) {
                        Text(stringResource(R.string.settings_backup_grant_access))
                    }
                }

                Spacer(Modifier.height(ThemeTokens.settingsGroupGapDp))
                GroupLabel(stringResource(R.string.settings_group_support))
                SettingsCard {
                    SettingsRow(
                        icon = Icons.Filled.Mail,
                        title = stringResource(R.string.settings_feedback),
                        value = Tunables.feedbackEmail,
                        onClick = { feedbackClick(context) },
                        testTag = "row_feedback",
                    )
                    // DS4 §3: the in-app language row is API 33+ only (below it
                    // the language is system-driven, 3.4.5).
                    if (Build.VERSION.SDK_INT >= Tunables.apiAppLocaleSettings) {
                        SettingsDivider()
                        val locale = LocalConfiguration.current.locales[0]
                        SettingsRow(
                            icon = Icons.Filled.Language,
                            title = stringResource(R.string.settings_language),
                            value = locale.displayLanguage.ifBlank { locale.toLanguageTag() },
                            onClick = {
                                context.startActivity(
                                    Intent(
                                        Settings.ACTION_APP_LOCALE_SETTINGS,
                                        Uri.fromParts("package", context.packageName, null),
                                    ),
                                )
                            },
                            testTag = "row_language",
                        )
                    }
                    SettingsDivider()
                    SettingsRow(
                        icon = Icons.Filled.PrivacyTip,
                        title = stringResource(R.string.settings_privacy),
                        onClick = {
                            context.startActivity(
                                Intent(Intent.ACTION_VIEW, Uri.parse(Tunables.privacyPolicyUrl)),
                            )
                        },
                        testTag = "row_privacy",
                    )
                    SettingsDivider()
                    SettingsRow(
                        icon = Icons.Filled.Description,
                        title = stringResource(R.string.settings_licenses),
                        onClick = { onNavigate(SettingsRoute.LIBRARIES) },
                        testTag = "row_licenses",
                    )
                    // UX4 §3.1 / DS4 §3: the diagnostics rows — debug + preview
                    // only; the hooks stay null in release, so the rows are
                    // absent there (gate G6).
                    DiagnosticsUiProvider.onShare?.let { onShare ->
                        SettingsDivider()
                        SettingsRow(
                            icon = Icons.Filled.BugReport,
                            title = stringResource(R.string.settings_diag),
                            onClick = { onShare() },
                            testTag = "row_diagnostics",
                        )
                    }
                    DiagnosticsUiProvider.onCrash?.let { onCrash ->
                        SettingsDivider()
                        SettingsRow(
                            icon = Icons.Filled.Warning,
                            title = stringResource(R.string.settings_diag_crash),
                            onClick = { onCrash() },
                            testTag = "row_diagnostics_crash",
                        )
                    }
                }

                // WP4 §1.2: «Ориентация» debug section — debug and preview
                // builds install it (UX8 §1 reproduces the rotation defect on
                // the owner-preview build); release keeps the hook null (G6).
                OrientationDebugUiProvider.section?.let { section ->
                    Spacer(Modifier.height(ThemeTokens.settingsGroupGapDp))
                    section()
                }
                // UX8 §1: «Демо-состояние» section — re-seed with/without
                // photos for the rotation captures; debug and preview only.
                DemoSeedUiProvider.section?.let { section ->
                    Spacer(Modifier.height(ThemeTokens.settingsGroupGapDp))
                    section()
                }
                Spacer(Modifier.height(ThemeTokens.settingsGroupGapDp))
            }
        }

        if (themeSheet) {
            ThemeSheet(
                selected = themeMode,
                onPick = { mode ->
                    themeSheet = false
                    scope.launch { settings.setThemeMode(mode.tag) }
                },
                onDismiss = { themeSheet = false },
            )
        }
        if (gridSheet) {
            GridSheet(
                gridLong = gridLong,
                gridShort = gridShort,
                onLongMinus = {
                    // REL1 §1: a smaller grid moves the data tiles first.
                    requestGridShrink(
                        (gridLong - 1).coerceIn(Tunables.gridLongMin, Tunables.gridLongMax),
                        gridShort,
                    )
                },
                onLongPlus = {
                    scope.launch {
                        settings.setGridLong(
                            (gridLong + 1).coerceIn(Tunables.gridLongMin, Tunables.gridLongMax),
                        )
                    }
                },
                onShortMinus = {
                    requestGridShrink(
                        gridLong,
                        (gridShort - 1).coerceIn(Tunables.gridShortMin, Tunables.gridShortMax),
                    )
                },
                onShortPlus = {
                    scope.launch {
                        settings.setGridShort(
                            (gridShort + 1).coerceIn(Tunables.gridShortMin, Tunables.gridShortMax),
                        )
                    }
                },
                gridPages = gridPages,
                onPagesMinus = {
                    // PGN1: a page-count reduction is blocked while a data tile
                    // still sits on a page that would disappear (owner decision:
                    // warn, never delete silently).
                    scope.launch {
                        val newPages =
                            (gridPages - 1).coerceIn(Tunables.gridPagesMin, Tunables.gridPagesMax)
                        val blocked = GridPaging.firstBlockedPage(
                            container.tileRepository.loadAll(),
                            GridSpec(gridLong, gridShort),
                            newPages,
                        )
                        if (blocked == null) {
                            settings.setGridPages(newPages)
                        } else {
                            Toast.makeText(
                                context,
                                // Gate G7: the string read goes through the
                                // configuration-aware Resources holder, not
                                // LocalContext (LocalContextGetResourceValueCall).
                                res.getString(R.string.settings_pages_blocked, blocked),
                                Toast.LENGTH_SHORT,
                            ).show()
                        }
                    }
                },
                onPagesPlus = {
                    scope.launch {
                        settings.setGridPages(
                            (gridPages + 1).coerceIn(Tunables.gridPagesMin, Tunables.gridPagesMax),
                        )
                    }
                },
                onDismiss = { gridSheet = false },
            )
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

        // §2.3: the replace confirmation — the archive is applied only after
        // «Заменить».
        pendingImport?.let { uri ->
            AlertDialog(
                onDismissRequest = { pendingImport = null },
                text = { Text(stringResource(R.string.settings_backup_confirm)) },
                confirmButton = {
                    TextButton(onClick = {
                        pendingImport = null
                        runImport(uri)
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
}

/** REL1 §1: a pending grid shrink — the new size and the computed plan. */
internal data class GridShrinkRequest(
    val newLong: Int,
    val newShort: Int,
    val plan: GridShrinker.Plan,
)

// ---- DS4 §3 frame parts ---------------------------------------------------------

/** The top bar: back arrow + bold title + the thin line under the bar. */
@Composable
private fun SettingsTopBar(title: String, onBack: () -> Unit) {
    val palette = LocalPalette.current
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .height(ThemeTokens.settingsTopBarRowDp)
                .padding(horizontal = ThemeTokens.screenPaddingDp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(ThemeTokens.iconButtonTouchDp)
                    .clickable(onClick = onBack),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = stringResource(R.string.settings_back),
                    tint = palette.onSurface,
                    modifier = Modifier.size(ThemeTokens.settingsTopBarBackDp),
                )
            }
            Spacer(Modifier.width(ThemeTokens.settingsRowIconGapDp))
            Text(
                text = title,
                color = palette.onSurface,
                fontSize = ThemeTokens.settingsTopBarTitleSp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f),
            )
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(ThemeTokens.settingsDividerHeightDp)
                .background(palette.outlineVariant),
        )
    }
}

/** The info card: app icon in an accent circle, name + version, no transition. */
@Composable
private fun InfoCard() {
    val palette = LocalPalette.current
    val shape = RoundedCornerShape(ThemeTokens.settingsCardCornerDp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(palette.surfaceContainer)
            .border(
                width = ThemeTokens.settingsCardBorderDp,
                color = palette.outlineVariant,
                shape = shape,
            )
            .padding(ThemeTokens.settingsRowPadHdP),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(ThemeTokens.settingsInfoCircleDp)
                .clip(CircleShape)
                .background(palette.accent.copy(alpha = ThemeTokens.settingsInfoCircleAlpha)),
            contentAlignment = Alignment.Center,
        ) {
            Image(
                // The mipmap is an adaptive-icon XML, which painterResource
                // rejects; the foreground vector is the glyph, the accent
                // circle above plays the adaptive background.
                painter = painterResource(R.drawable.ic_launcher_foreground),
                contentDescription = null,
                modifier = Modifier.size(ThemeTokens.settingsInfoIconDp),
            )
        }
        Spacer(Modifier.width(ThemeTokens.settingsRowIconGapDp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = stringResource(R.string.app_name),
                color = palette.onSurface,
                fontSize = ThemeTokens.settingsInfoTitleSp,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = stringResource(R.string.settings_version_line, BuildConfig.VERSION_NAME) +
                    " · GPL-3.0",
                color = palette.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

/** The uppercase muted group label above a card (DS4 §3: the sample's caps). */
@Composable
private fun GroupLabel(text: String) {
    Text(
        text = text.uppercase(),
        color = LocalPalette.current.onSurfaceVariant,
        fontSize = ThemeTokens.settingsGroupLabelSp,
        fontWeight = FontWeight.Medium,
        modifier = Modifier.padding(
            start = ThemeTokens.settingsRowPadHdP,
            bottom = ThemeTokens.settingsGroupLabelGapDp,
        ),
    )
}

/** The 16 dp card: surfaceContainer fill + 1 dp outlineVariant border. */
@Composable
private fun SettingsCard(content: @Composable ColumnScope.() -> Unit) {
    val palette = LocalPalette.current
    val shape = RoundedCornerShape(ThemeTokens.settingsCardCornerDp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(palette.surfaceContainer)
            .border(
                width = ThemeTokens.settingsCardBorderDp,
                color = palette.outlineVariant,
                shape = shape,
            ),
        content = content,
    )
}

/**
 * One 56 dp settings row: 24 dp icon left, the title, the muted value and/or
 * the chevron right (DS4 §3). [content] draws a custom right-side widget
 * (the background miniature); the chevron always follows it.
 */
@Composable
private fun SettingsRow(
    icon: ImageVector,
    title: String,
    value: String? = null,
    onClick: () -> Unit,
    testTag: String,
    content: (@Composable RowScope.() -> Unit)? = null,
) {
    val palette = LocalPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(ThemeTokens.settingsRowHeightDp)
            .testTag(testTag)
            .clickable(onClick = onClick)
            .padding(horizontal = ThemeTokens.settingsRowPadHdP),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = palette.onSurfaceVariant,
            modifier = Modifier.size(ThemeTokens.settingsRowIconDp),
        )
        Spacer(Modifier.width(ThemeTokens.settingsRowIconGapDp))
        Text(
            text = title,
            color = palette.onSurface,
            style = MaterialTheme.typography.bodyLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        content?.invoke(this)
        value?.let {
            Text(
                text = it,
                color = palette.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.width(ThemeTokens.settingsRowIconGapDp))
        }
        Icon(
            imageVector = Icons.Filled.ChevronRight,
            contentDescription = null,
            tint = palette.onSurfaceVariant,
            modifier = Modifier.size(ThemeTokens.settingsChevronDp),
        )
    }
}

/** The divider between rows, indented to the text start (DS4 §3). */
@Composable
private fun SettingsDivider() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(
                start = ThemeTokens.settingsRowPadHdP +
                    ThemeTokens.settingsRowIconDp +
                    ThemeTokens.settingsRowIconGapDp,
            )
            .height(ThemeTokens.settingsDividerHeightDp)
            .background(LocalPalette.current.outlineVariant),
    )
}

/** The theme name shown on the «Тема» row value (DS4 §3). */
@Composable
private fun themeName(mode: ThemeMode): String = stringResource(
    when (mode) {
        ThemeMode.SYSTEM -> R.string.settings_theme_system
        ThemeMode.LIGHT -> R.string.settings_theme_light
        ThemeMode.DARK -> R.string.settings_theme_dark
    },
)

/** The 24 dp miniature of the picked background on the «Фон экрана» row: the
 *  bundled or disk picture (BG2 §1), otherwise the colour brush — the swatch
 *  pair, the flat custom colour (BG2 §2) or the theme pair for a disk
 *  background whose file is gone. */
@Composable
private fun BackgroundMini(bg: AppBackground, importer: PhotoImporter) {
    val palette = LocalPalette.current
    val model: Any? = bg.imageRes() ?: bg.diskFile(importer)
    if (model != null) {
        AsyncImage(
            model = model,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .size(ThemeTokens.settingsBgMiniDp)
                .clip(RoundedCornerShape(ThemeTokens.settingsBgMiniCornerDp))
                .border(
                    width = ThemeTokens.settingsBgSwatchBorderDp,
                    color = palette.outlineVariant,
                    shape = RoundedCornerShape(ThemeTokens.settingsBgMiniCornerDp),
                ),
        )
    } else {
        val (top, bottom) = bg.colorPair(palette)
        Box(
            modifier = Modifier
                .size(ThemeTokens.settingsBgMiniDp)
                .clip(CircleShape)
                .background(Brush.verticalGradient(listOf(top, bottom)))
                .border(
                    width = ThemeTokens.settingsBgSwatchBorderDp,
                    color = palette.onSurface.copy(alpha = ThemeTokens.settingsBgBorderAlpha),
                    shape = CircleShape,
                ),
        )
    }
    Spacer(Modifier.width(ThemeTokens.settingsRowIconGapDp))
}

// ---- DS4 §3 sheets ---------------------------------------------------------------

/** The theme bottom sheet: three options, the picked one checked (DS4 §3). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ThemeSheet(
    selected: ThemeMode,
    onPick: (ThemeMode) -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier.padding(
                horizontal = ThemeTokens.screenPaddingDp,
            ),
        ) {
            ThemeMode.entries.forEach { mode ->
                ThemeOptionRow(
                    label = stringResource(
                        when (mode) {
                            ThemeMode.SYSTEM -> R.string.settings_theme_system
                            ThemeMode.LIGHT -> R.string.settings_theme_light
                            ThemeMode.DARK -> R.string.settings_theme_dark
                        },
                    ),
                    selected = mode == selected,
                    onClick = { onPick(mode) },
                )
            }
            Spacer(Modifier.height(ThemeTokens.screenPaddingDp))
        }
    }
}

@Composable
private fun ThemeOptionRow(label: String, selected: Boolean, onClick: () -> Unit) {
    val palette = LocalPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(ThemeTokens.settingsRowHeightDp)
            .clickable(onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            color = if (selected) palette.accent else palette.onSurface,
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.weight(1f),
        )
        if (selected) {
            Icon(
                imageVector = Icons.Filled.Check,
                contentDescription = null,
                tint = palette.accent,
                modifier = Modifier.size(ThemeTokens.settingsRowIconDp),
            )
        }
    }
}

/** The grid-size bottom sheet: the three steppers with their REL1 shrink flow
 *  (PGN1 adds the page count of the main-screen pager). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun GridSheet(
    gridLong: Int,
    gridShort: Int,
    onLongMinus: () -> Unit,
    onLongPlus: () -> Unit,
    onShortMinus: () -> Unit,
    onShortPlus: () -> Unit,
    gridPages: Int,
    onPagesMinus: () -> Unit,
    onPagesPlus: () -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    horizontal = ThemeTokens.screenPaddingDp,
                ),
        ) {
            StepperRow(
                label = stringResource(R.string.settings_grid_long),
                value = gridLong.toString(),
                minusEnabled = gridLong > Tunables.gridLongMin,
                plusEnabled = gridLong < Tunables.gridLongMax,
                minusTag = "stepper_long_minus",
                plusTag = "stepper_long_plus",
                onMinus = onLongMinus,
                onPlus = onLongPlus,
            )
            StepperRow(
                label = stringResource(R.string.settings_grid_short),
                value = gridShort.toString(),
                minusEnabled = gridShort > Tunables.gridShortMin,
                plusEnabled = gridShort < Tunables.gridShortMax,
                minusTag = "stepper_short_minus",
                plusTag = "stepper_short_plus",
                onMinus = onShortMinus,
                onPlus = onShortPlus,
            )
            StepperRow(
                label = stringResource(R.string.settings_grid_pages),
                value = gridPages.toString(),
                minusEnabled = gridPages > Tunables.gridPagesMin,
                plusEnabled = gridPages < Tunables.gridPagesMax,
                minusTag = "stepper_pages_minus",
                plusTag = "stepper_pages_plus",
                onMinus = onPagesMinus,
                onPlus = onPagesPlus,
            )
            Spacer(Modifier.height(ThemeTokens.screenPaddingDp))
        }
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

// ---- Background picker (DS4 §4.2) ------------------------------------------------

/**
 * The background screen (DS4 §4.2 + BG2): three sections — «Цвет» (the eight
 * DS3 §2.4 swatches plus the arbitrary-colour pick of BG2 §2), «Изображение»
 * (the five owner pictures as screen-proportion thumbnails) and «С диска»
 * (BG2 §1: the owner's disk pictures as thumbnails plus the «add» action that
 * opens the SAF picker); the picked item carries the accent check / border and
 * applies immediately.
 */
@Composable
private fun BackgroundPickerScreen(
    container: AppContainer,
    onBack: () -> Unit,
) {
    val settings = container.settings
    val scope = rememberCoroutineScope()
    val bgKey by settings.bgColor.collectAsState(initial = null)
    val current = AppBackground.fromKey(bgKey)
    // BG2 §1: the owner's disk pictures — listed here, added through the SAF
    // picker and selected right after a successful import.
    var diskNames by remember { mutableStateOf<List<String>>(emptyList()) }
    var diskImageError by remember { mutableStateOf<String?>(null) }
    val diskImageErrorText = stringResource(R.string.settings_bg_image_error)
    LaunchedEffect(Unit) {
        diskNames = withContext(Dispatchers.IO) { container.photoImporter.listBackgrounds() }
    }
    val diskImagePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val stem = container.photoImporter.importBackground(uri)
            if (stem != null) {
                diskImageError = null
                diskNames = withContext(Dispatchers.IO) {
                    container.photoImporter.listBackgrounds()
                }
                settings.setBgColor(AppBackground.Disk(stem).key)
            } else {
                diskImageError = diskImageErrorText
            }
        }
    }
    // BG2 §2: the arbitrary-colour picker sheet; seeded with the stored custom
    // colour, otherwise the palette accent.
    var colorSheet by remember { mutableStateOf(false) }
    val customSeed = (current as? AppBackground.Custom)
        ?.let { AppBackground.colorOf(it) }
        ?: LocalPalette.current.accent
    Box(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState()),
        ) {
            SettingsTopBar(stringResource(R.string.settings_bg_title), onBack)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = ThemeTokens.screenPaddingDp),
            ) {
                Spacer(Modifier.height(ThemeTokens.settingsInfoTopGapDp))
                GroupLabel(stringResource(R.string.settings_bg_section_color))
                SettingsCard {
                    Column(
                        modifier = Modifier.padding(ThemeTokens.settingsRowPadHdP),
                        verticalArrangement = Arrangement.spacedBy(
                            ThemeTokens.editorChipPadDp,
                        ),
                    ) {
                        BackgroundChoice.ALL.chunked(ThemeTokens.settingsBgSwatchColumns)
                            .forEach { row ->
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(
                                        ThemeTokens.editorChipPadDp,
                                    ),
                                ) {
                                    row.forEach { choice ->
                                        BackgroundSwatch(
                                            choice = choice,
                                            selected = current == AppBackground.Color(choice),
                                            modifier = Modifier.weight(1f),
                                            onClick = {
                                                scope.launch {
                                                    settings.setBgColor(
                                                        AppBackground.Color(choice).key,
                                                    )
                                                }
                                            },
                                        )
                                    }
                                }
                            }
                        // BG2 §2: the ninth cell — the arbitrary colour.
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(
                                ThemeTokens.editorChipPadDp,
                            ),
                        ) {
                            CustomColorSwatch(
                                selected = current is AppBackground.Custom,
                                color = (current as? AppBackground.Custom)
                                    ?.let { AppBackground.colorOf(it) },
                                onClick = { colorSheet = true },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
                Spacer(Modifier.height(ThemeTokens.settingsGroupGapDp))
                GroupLabel(stringResource(R.string.settings_bg_section_image))
                SettingsCard {
                    Row(
                        modifier = Modifier.padding(ThemeTokens.settingsRowPadHdP),
                        horizontalArrangement = Arrangement.spacedBy(
                            ThemeTokens.editorNudgePairGapDp,
                        ),
                    ) {
                        for (index in 1..AppBackground.imageCount) {
                            BackgroundThumb(
                                model = AppBackground.drawableRes(index),
                                cdText = stringResource(bgImageCdRes(index)),
                                selected = current == AppBackground.Image(index),
                                tag = "sw_bg_image_$index",
                                onClick = {
                                    scope.launch {
                                        settings.setBgColor(AppBackground.Image(index).key)
                                    }
                                },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
                // BG2 §1: the owner's disk pictures — the stored files as
                // thumbnails (rows of five, like the bundled pictures) plus
                // the «add» action under them.
                Spacer(Modifier.height(ThemeTokens.settingsGroupGapDp))
                GroupLabel(stringResource(R.string.settings_bg_section_disk))
                SettingsCard {
                    Column(
                        modifier = Modifier.padding(ThemeTokens.settingsRowPadHdP),
                        verticalArrangement = Arrangement.spacedBy(
                            ThemeTokens.editorChipPadDp,
                        ),
                    ) {
                        diskNames.chunked(ThemeTokens.settingsBgThumbCount).forEach { row ->
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(
                                    ThemeTokens.editorNudgePairGapDp,
                                ),
                            ) {
                                row.forEach { name ->
                                    val file = container.photoImporter.backgroundFile(name)
                                        ?: return@forEach
                                    BackgroundThumb(
                                        model = file,
                                        cdText = stringResource(R.string.settings_bg_disk_cd, name),
                                        selected = current == AppBackground.Disk(name),
                                        tag = "sw_bg_disk_$name",
                                        onClick = {
                                            scope.launch {
                                                settings.setBgColor(AppBackground.Disk(name).key)
                                            }
                                        },
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                            }
                        }
                        Row(
                            modifier = Modifier
                                .testTag("bg_add_image")
                                .clickable { diskImagePicker.launch(arrayOf("image/*")) }
                                .padding(vertical = ThemeTokens.editorChipPadDp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Add,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(ThemeTokens.settingsBgAddIconDp),
                            )
                            Spacer(Modifier.width(ThemeTokens.settingsRowIconGapDp))
                            Text(
                                text = stringResource(R.string.settings_bg_add_image),
                                color = MaterialTheme.colorScheme.primary,
                                style = MaterialTheme.typography.bodyLarge,
                            )
                        }
                        val diskError = diskImageError
                        if (diskError != null) {
                            Text(
                                text = diskError,
                                color = MaterialTheme.colorScheme.error,
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.testTag("bg_image_error"),
                            )
                        }
                    }
                }
                Spacer(Modifier.height(ThemeTokens.settingsGroupGapDp))
            }
        }
    }
    if (colorSheet) {
        ColorPickerSheet(
            seed = customSeed,
            onApply = { color ->
                scope.launch {
                    settings.setBgColor(
                        AppBackground.Custom(
                            (composeToArgb(color) and StandardConstants.RGB_MASK).toLong(),
                        ).key,
                    )
                }
                colorSheet = false
            },
            onDismiss = { colorSheet = false },
        )
    }
}

/**
 * One background thumbnail (DS4 §4.2 + BG2 §1): the picture — a bundled
 * drawable or the owner's disk file — at screen proportion, 8 dp corners; the
 * picked one gets the accent border and the check circle.
 */
@Composable
private fun BackgroundThumb(
    model: Any,
    cdText: String,
    selected: Boolean,
    tag: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalPalette.current
    Box(
        modifier = modifier
            .testTag(tag)
            .aspectRatio(ThemeTokens.settingsBgThumbAspect)
            .clip(RoundedCornerShape(ThemeTokens.settingsBgThumbCornerDp))
            .border(
                width = if (selected) {
                    ThemeTokens.settingsBgSelectedBorderDp
                } else {
                    ThemeTokens.settingsBgSwatchBorderDp
                },
                color = if (selected) palette.accent else palette.outlineVariant,
                shape = RoundedCornerShape(ThemeTokens.settingsBgThumbCornerDp),
            )
            .clickable(onClick = onClick)
            .semantics {
                contentDescription = cdText
            },
        contentAlignment = Alignment.Center,
    ) {
        AsyncImage(
            model = model,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
        if (selected) {
            Box(
                modifier = Modifier
                    .size(ThemeTokens.settingsBgThumbCheckCircleDp)
                    .clip(CircleShape)
                    .background(palette.accent),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Filled.Check,
                    contentDescription = null,
                    tint = palette.accentOn,
                    modifier = Modifier.size(ThemeTokens.settingsBgThumbCheckIconDp),
                )
            }
        }
    }
}

/** Content-description resources of the five image backgrounds, 1-based (gate
 *  G1 keeps the indices out of literals — the list is indexed, not matched). */
private val BG_IMAGE_CDS = listOf(
    R.string.settings_bg_cd_image_1,
    R.string.settings_bg_cd_image_2,
    R.string.settings_bg_cd_image_3,
    R.string.settings_bg_cd_image_4,
    R.string.settings_bg_cd_image_5,
)

/** Content-description resource of one image background (DS4 §4.2). */
private fun bgImageCdRes(index: Int): Int = BG_IMAGE_CDS[index - 1]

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
    modifier: Modifier = Modifier,
) {
    val palette = LocalPalette.current
    val (top, bottom) = choice.backgroundPair(palette)
    val cdText = stringResource(cdRes(choice))
    // Owner 2026-12-13: the swatch carries its name as a visible label — the
    // auto pick was unrecognisable among plain circles.
    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            modifier = Modifier
                .testTag("sw_bg_" + choice.key)
                .size(ThemeTokens.settingsBgSwatchDp)
                .clip(CircleShape)
                .background(Brush.verticalGradient(listOf(top, bottom)))
                .border(
                    width = ThemeTokens.settingsBgSwatchBorderDp,
                    color = if (selected) {
                        palette.accent
                    } else {
                        palette.onSurface.copy(alpha = ThemeTokens.settingsBgBorderAlpha)
                    },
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
                    tint = choice.foreground(top, bottom, Color.Black),
                    modifier = Modifier.size(ThemeTokens.settingsBgCheckDp),
                )
            }
        }
        Spacer(Modifier.height(ThemeTokens.settingsBgSwatchLabelGapDp))
        Text(
            text = cdText,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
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

/** BG2 §2: an ARGB int (android.graphics.Color) → the Compose colour. */
private fun argbToCompose(argb: Int): Color = Color(
    red = android.graphics.Color.red(argb) / StandardConstants.BYTE_SPAN_F,
    green = android.graphics.Color.green(argb) / StandardConstants.BYTE_SPAN_F,
    blue = android.graphics.Color.blue(argb) / StandardConstants.BYTE_SPAN_F,
)

/** BG2 §2: the Compose colour → the opaque ARGB int of android.graphics.Color
 *  (Color.rgb clamps every channel to 0..255). */
private fun composeToArgb(color: Color): Int = android.graphics.Color.rgb(
    (color.red * StandardConstants.BYTE_SPAN_F).roundToInt(),
    (color.green * StandardConstants.BYTE_SPAN_F).roundToInt(),
    (color.blue * StandardConstants.BYTE_SPAN_F).roundToInt(),
)

/**
 * BG2 §2: the ninth colour cell — the arbitrary colour from the picker. Until
 * one is picked the circle shows the hue gradient; the picked one carries the
 * accent border and the contrast-checked mark, like [BackgroundSwatch].
 */
@Composable
private fun CustomColorSwatch(
    selected: Boolean,
    color: Color?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalPalette.current
    val cdText = stringResource(R.string.settings_bg_custom_color)
    val fill = color?.let { Brush.verticalGradient(listOf(it, it)) }
        ?: Brush.linearGradient(ThemeTokens.settingsBgHueGradient)
    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            modifier = Modifier
                .testTag("sw_bg_custom")
                .size(ThemeTokens.settingsBgSwatchDp)
                .clip(CircleShape)
                .background(fill)
                .border(
                    width = if (selected) {
                        ThemeTokens.settingsBgSelectedBorderDp
                    } else {
                        ThemeTokens.settingsBgSwatchBorderDp
                    },
                    color = if (selected) {
                        palette.accent
                    } else {
                        palette.onSurface.copy(alpha = ThemeTokens.settingsBgBorderAlpha)
                    },
                    shape = CircleShape,
                )
                .clickable(onClick = onClick)
                .semantics {
                    contentDescription = cdText
                },
            contentAlignment = Alignment.Center,
        ) {
            if (selected && color != null) {
                Icon(
                    imageVector = Icons.Filled.Check,
                    contentDescription = null,
                    tint = BackgroundChoice.AUTO.foreground(color, color, Color.Black),
                    modifier = Modifier.size(ThemeTokens.settingsBgCheckDp),
                )
            }
        }
        Spacer(Modifier.height(ThemeTokens.settingsBgSwatchLabelGapDp))
        Text(
            text = cdText,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
    }
}

/**
 * BG2 §2: the arbitrary-colour picker sheet — a saturation/value square over
 * the chosen hue and a hue slider, both tap/drag surfaces; the preview circle
 * shows the colour under the finger. «Применить» hands the pick to the caller
 * (which stores `custom:#RRGGBB`), «Отмена» discards it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ColorPickerSheet(
    seed: Color,
    onApply: (Color) -> Unit,
    onDismiss: () -> Unit,
) {
    val palette = LocalPalette.current
    val seedHsv = remember(seed) {
        FloatArray(StandardConstants.HSV_INDEX_V + 1).also {
            android.graphics.Color.colorToHSV(composeToArgb(seed), it)
        }
    }
    var hue by remember(seed) {
        mutableFloatStateOf(seedHsv[StandardConstants.HSV_INDEX_H])
    }
    var sat by remember(seed) {
        mutableFloatStateOf(seedHsv[StandardConstants.HSV_INDEX_S])
    }
    var bri by remember(seed) {
        mutableFloatStateOf(seedHsv[StandardConstants.HSV_INDEX_V])
    }
    val picked = argbToCompose(android.graphics.Color.HSVToColor(floatArrayOf(hue, sat, bri)))
    val svCd = stringResource(R.string.settings_bg_picker_sv_cd)
    val hueCd = stringResource(R.string.settings_bg_picker_hue_cd)
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier.padding(
                start = ThemeTokens.screenPaddingDp,
                end = ThemeTokens.screenPaddingDp,
                bottom = ThemeTokens.screenPaddingDp,
            ),
            verticalArrangement = Arrangement.spacedBy(ThemeTokens.editorChipPadDp),
        ) {
            Text(
                text = stringResource(R.string.settings_bg_picker_title),
                color = palette.onSurface,
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(top = ThemeTokens.editorChipPadDp),
            )
            // The saturation/value square over the hue — tap or drag sets both.
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(ThemeTokens.settingsBgPickerSquareHeightDp)
                    .clip(RoundedCornerShape(ThemeTokens.settingsBgThumbCornerDp))
                    .background(
                        argbToCompose(android.graphics.Color.HSVToColor(floatArrayOf(hue, 1f, 1f))),
                    )
                    .pointerInput(Unit) {
                        awaitEachGesture {
                            awaitFirstDown(requireUnconsumed = false).consume()
                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.pressed } ?: break
                                if (size.width > 0f && size.height > 0f) {
                                    sat = (change.position.x / size.width).coerceIn(0f, 1f)
                                    bri = (1f - change.position.y / size.height).coerceIn(0f, 1f)
                                }
                                change.consume()
                            }
                        }
                    }
                    .semantics {
                        contentDescription = svCd
                    },
            ) {
                Canvas(Modifier.fillMaxSize()) {
                    drawRect(Brush.horizontalGradient(listOf(Color.White, Color.Transparent)))
                    drawRect(Brush.verticalGradient(listOf(Color.Transparent, Color.Black)))
                    val markerR = with(density) {
                        ThemeTokens.settingsBgPickerMarkerDp.toPx()
                    } * StandardConstants.HALF_F
                    val markerCenter = Offset(sat * size.width, (1f - bri) * size.height)
                    drawCircle(color = Color.White, radius = markerR, center = markerCenter)
                    drawCircle(
                        color = Color.Black,
                        radius = markerR,
                        center = markerCenter,
                        style = Stroke(
                            width = with(density) {
                                ThemeTokens.settingsBgSelectedBorderDp.toPx()
                            },
                        ),
                    )
                }
            }
            // The hue slider — drag or tap sets the hue.
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(ThemeTokens.settingsBgPickerHueHeightDp)
                    .clip(RoundedCornerShape(ThemeTokens.settingsBgThumbCornerDp))
                    .pointerInput(Unit) {
                        awaitEachGesture {
                            awaitFirstDown(requireUnconsumed = false).consume()
                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.pressed } ?: break
                                if (size.width > 0f) {
                                    hue = (change.position.x / size.width).coerceIn(0f, 1f) *
                                        StandardConstants.HUE_FULL_TURN_DEGREES
                                }
                                change.consume()
                            }
                        }
                    }
                    .semantics {
                        contentDescription = hueCd
                    },
            ) {
                Canvas(Modifier.fillMaxSize()) {
                    drawRect(Brush.linearGradient(ThemeTokens.settingsBgHueGradient))
                }
            }
            // The preview circle + the two actions.
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .testTag("color_picker_preview")
                        .size(ThemeTokens.settingsBgSwatchDp)
                        .clip(CircleShape)
                        .background(picked)
                        .border(
                            width = ThemeTokens.settingsBgSwatchBorderDp,
                            color = palette.outlineVariant,
                            shape = CircleShape,
                        ),
                )
                Spacer(Modifier.weight(1f))
                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier.testTag("color_picker_cancel"),
                ) {
                    Text(stringResource(R.string.settings_backup_confirm_cancel))
                }
                TextButton(
                    onClick = { onApply(picked) },
                    modifier = Modifier.testTag("color_picker_apply"),
                ) {
                    Text(stringResource(R.string.settings_bg_picker_apply))
                }
            }
        }
    }
}

// ---- Backup .ppad helpers (UX3 §2) ------------------------------------------------

/** §2.2: the export document MIME and the suggested-name date format. */
private const val BACKUP_MIME = "application/octet-stream"
private const val BACKUP_MIME_ANY = "*/*"
private val EXPORT_NAME_FORMAT = DateTimeFormatter.ofPattern("yyyyMMdd-HHmm")
private const val TAG = "PP_SETTINGS"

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
    PpadErrorKind.NO_ACCESS to stringResource(R.string.settings_backup_error_no_access),
    PpadErrorKind.NOT_FOUND to stringResource(R.string.settings_backup_error_not_found),
    PpadErrorKind.NO_SPACE to stringResource(R.string.settings_backup_error_no_space),
    PpadErrorKind.IO_FAILED to stringResource(R.string.settings_backup_error_io),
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

// ---- Licenses sub-route (3.4.7) ------------------------------------------------

/** AboutLibraries M3 list over the plugin-generated `R.raw.aboutlibraries`. */
@Composable
private fun LibrariesScreen(onBack: () -> Unit) {
    // produceLibraries reads the raw JSON off the main thread; null until loaded.
    val libs by produceLibraries(R.raw.aboutlibraries)
    val palette = LocalPalette.current
    Box(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Column(modifier = Modifier.fillMaxSize()) {
            SettingsTopBar(stringResource(R.string.settings_licenses), onBack)
            if (libs == null) {
                Text(
                    text = stringResource(R.string.settings_licenses_loading),
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(ThemeTokens.screenPaddingDp),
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