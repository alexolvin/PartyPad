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
        val themeMode: String?,
        val bgColor: String?,
    )

    suspend fun snapshot(): Snapshot =
        context.settingsDataStore.data.map {
            Snapshot(
                gridLong = it[KEY_GRID_LONG] ?: Tunables.gridLongDefault,
                gridShort = it[KEY_GRID_SHORT] ?: Tunables.gridShortDefault,
                themeMode = it[KEY_THEME_MODE],
                bgColor = it[KEY_BG_COLOR],
            )
        }.first()

    /** Replaces the whole exportable set in one edit. */
    suspend fun applySnapshot(s: Snapshot) = edit {
        it.remove(KEY_GRID_LONG)
        it.remove(KEY_GRID_SHORT)
        it.remove(KEY_THEME_MODE)
        it.remove(KEY_BG_COLOR)
        it[KEY_GRID_LONG] = s.gridLong
        it[KEY_GRID_SHORT] = s.gridShort
        s.themeMode?.let { v -> it[KEY_THEME_MODE] = v }
        s.bgColor?.let { v -> it[KEY_BG_COLOR] = v }
    }

    private suspend fun edit(transform: (MutablePreferences) -> Unit) {
        context.settingsDataStore.edit { transform(it) }
    }

    private companion object {
        val KEY_GRID_LONG = intPreferencesKey("grid_long")
        val KEY_GRID_SHORT = intPreferencesKey("grid_short")
        val KEY_THEME_MODE = stringPreferencesKey("theme_mode")
        val KEY_BG_COLOR = stringPreferencesKey("bg_color")
        val KEY_TREE_GRANTS = stringSetPreferencesKey("audio_tree_grants")
    }
}
