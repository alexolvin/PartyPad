package io.github.alexolvin.partypad.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import io.github.alexolvin.partypad.config.Tunables
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.settingsDataStore: DataStore<Preferences> by
    preferencesDataStore(name = "settings")

/**
 * User preferences (3.7, 3.4). Defaults come from [Tunables]: grid 5×2.
 * The UI language follows the system (DS3 §2.5). Per-tile fade/gain lives in
 * the `tiles` table (UX3 §1), not here.
 */
class SettingsDataStore(private val context: Context) {

    val gridLong: Flow<Int> = context.settingsDataStore.data
        .map { it[KEY_GRID_LONG] ?: Tunables.gridLongDefault }

    val gridShort: Flow<Int> = context.settingsDataStore.data
        .map { it[KEY_GRID_SHORT] ?: Tunables.gridShortDefault }

    /** PGN1: the number of grid pages swiped on the main screen. */
    val gridPages: Flow<Int> = context.settingsDataStore.data
        .map { it[KEY_GRID_PAGES] ?: Tunables.gridPagesDefault }

    /** PGN2: the per-page names, index 0..[Tunables.gridPagesMax]-1; an empty
     *  entry means «not renamed» — the header then shows the app title. The
     *  names are display-only preferences: they never count as tile data, so
     *  they never block a page-count reduction. */
    val pageNames: Flow<List<String>> = context.settingsDataStore.data
        .map { prefs ->
            (0 until Tunables.gridPagesMax).map { prefs[PAGE_NAME_KEYS[it]] ?: "" }
        }

    /** U1: theme choice tag ("system"/"light"/"dark"); null == system default. */
    val themeMode: Flow<String?> = context.settingsDataStore.data.map { it[KEY_THEME_MODE] }

    /** DS3 §2.4: main-screen background key; null or unknown == auto. */
    val bgColor: Flow<String?> = context.settingsDataStore.data.map { it[KEY_BG_COLOR] }

    /**
     * WP4 §3.4: the tree grants the owner approved («Разрешить» →
     * `ACTION_OPEN_DOCUMENT_TREE`). Files under a memorized tree bind without
     * a new prompt. Device-side: never a backup concern.
     */
    val audioTreeGrants: Flow<Set<String>> =
        context.settingsDataStore.data.map { it[KEY_TREE_GRANTS] ?: emptySet() }

    suspend fun setGridLong(value: Int) = edit { it[KEY_GRID_LONG] = value }

    suspend fun setGridShort(value: Int) = edit { it[KEY_GRID_SHORT] = value }

    /** PGN1: the page count; the stepper clamps to the [Tunables] range. */
    suspend fun setGridPages(value: Int) = edit { it[KEY_GRID_PAGES] = value }

    /** PGN2: name the [page]-th grid page (0-based, clamped); an empty or
     *  blank name removes it — the header falls back to the app title. */
    suspend fun setPageName(page: Int, name: String) = edit {
        val p = page.coerceIn(0, Tunables.gridPagesMax - 1)
        val trimmed = name.trim()
        if (trimmed.isEmpty()) it.remove(PAGE_NAME_KEYS[p]) else it[PAGE_NAME_KEYS[p]] = trimmed
    }

    suspend fun setThemeMode(value: String?) = edit {
        if (value == null) it.remove(KEY_THEME_MODE) else it[KEY_THEME_MODE] = value
    }

    /** DS3 §2.4: the key is stored verbatim; [io.github.alexolvin.partypad.config.BackgroundChoice.fromKey]
     *  maps unknown values back to auto. */
    suspend fun setBgColor(value: String) = edit { it[KEY_BG_COLOR] = value }

    /** WP4 §3.4: remember a tree grant (the URI string); additive, no dedup needed. */
    suspend fun addTreeGrant(uri: String) = edit {
        it[KEY_TREE_GRANTS] = (it[KEY_TREE_GRANTS] ?: emptySet()) + uri
    }

    /** WP4 §3.4: forget every memorized tree (the owner revokes via the system UI). */
    suspend fun clearTreeGrants() = edit { it.remove(KEY_TREE_GRANTS) }

    /**
     * UX3 §2: the exportable/importable preference set — every DataStore key
     * except [audioTreeGrants] (device-side, never a backup concern).
     * Null theme = system default.
     */
    data class Snapshot(
        val gridLong: Int,
        val gridShort: Int,
        val gridPages: Int,
        val themeMode: String?,
        val bgColor: String?,
        /** PGN2: per-page names ("" = not renamed); empty == no names stored. */
        val pageNames: List<String> = emptyList(),
    )

    suspend fun snapshot(): Snapshot =
        context.settingsDataStore.data.map {
            Snapshot(
                gridLong = it[KEY_GRID_LONG] ?: Tunables.gridLongDefault,
                gridShort = it[KEY_GRID_SHORT] ?: Tunables.gridShortDefault,
                gridPages = it[KEY_GRID_PAGES] ?: Tunables.gridPagesDefault,
                themeMode = it[KEY_THEME_MODE],
                bgColor = it[KEY_BG_COLOR],
                pageNames = (0 until Tunables.gridPagesMax)
                    .map { i -> it[PAGE_NAME_KEYS[i]] ?: "" },
            )
        }.first()

    /** Replaces the whole exportable set in one edit. */
    suspend fun applySnapshot(s: Snapshot) = edit {
        it.remove(KEY_GRID_LONG)
        it.remove(KEY_GRID_SHORT)
        it.remove(KEY_GRID_PAGES)
        it.remove(KEY_THEME_MODE)
        it.remove(KEY_BG_COLOR)
        PAGE_NAME_KEYS.forEach { k -> it.remove(k) }
        it[KEY_GRID_LONG] = s.gridLong
        it[KEY_GRID_SHORT] = s.gridShort
        it[KEY_GRID_PAGES] = s.gridPages
        s.themeMode?.let { v -> it[KEY_THEME_MODE] = v }
        s.bgColor?.let { v -> it[KEY_BG_COLOR] = v }
        s.pageNames.take(Tunables.gridPagesMax).forEachIndexed { i, name ->
            val trimmed = name.trim()
            if (trimmed.isNotEmpty()) it[PAGE_NAME_KEYS[i]] = trimmed
        }
    }

    private suspend fun edit(transform: (MutablePreferences) -> Unit) {
        context.settingsDataStore.edit { transform(it) }
    }

    private companion object {
        val KEY_GRID_LONG = intPreferencesKey("grid_long")
        val KEY_GRID_SHORT = intPreferencesKey("grid_short")
        val KEY_GRID_PAGES = intPreferencesKey("grid_pages")
        val KEY_THEME_MODE = stringPreferencesKey("theme_mode")
        val KEY_BG_COLOR = stringPreferencesKey("bg_color")
        val KEY_TREE_GRANTS = stringSetPreferencesKey("audio_tree_grants")
        // PGN2: one key per page slot ("" entries are absent, not stored).
        val PAGE_NAME_KEYS = (0 until Tunables.gridPagesMax)
            .map { stringPreferencesKey("page_name_$it") }
    }
}
