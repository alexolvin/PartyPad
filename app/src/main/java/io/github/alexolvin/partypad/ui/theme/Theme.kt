package io.github.alexolvin.partypad.ui.theme

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowInsetsControllerCompat
import io.github.alexolvin.partypad.config.ThemeMode
import io.github.alexolvin.partypad.config.ThemeTokens

/**
 * The palette the current theme resolved to (U1). ui/ reads it for anything the
 * Material3 scheme does not carry (placeholder colours); no literal in ui/ (G1).
 */
val LocalPalette = staticCompositionLocalOf { ThemeTokens.darkPalette }

private fun darkScheme(p: ThemeTokens.ThemePalette) = darkColorScheme(
    primary = p.primary,
    onPrimary = p.onPrimary,
    background = p.background,
    surface = p.surface,
    onSurface = p.onSurface,
    onSurfaceVariant = p.onSurfaceVariant,
    error = p.error,
)

private fun lightScheme(p: ThemeTokens.ThemePalette) = lightColorScheme(
    primary = p.primary,
    onPrimary = p.onPrimary,
    background = p.background,
    surface = p.surface,
    onSurface = p.onSurface,
    onSurfaceVariant = p.onSurfaceVariant,
    error = p.error,
)

/**
 * U1 item 1/2: [themeMode] (SYSTEM default) resolves against the system night
 * mode; the chosen palette applies immediately (recomposition, no restart).
 * System-bar icons follow the theme via WindowInsetsControllerCompat.
 * TileColor frame colours are applied directly from ThemeTokens on the tile
 * (UX4 §2.1), not through the color scheme.
 */
@Composable
fun PartyPadTheme(
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    content: @Composable () -> Unit,
) {
    val dark = themeMode.resolve(isSystemInDarkTheme())
    val palette = if (dark) ThemeTokens.darkPalette else ThemeTokens.lightPalette
    val context = LocalContext.current
    val view = LocalView.current
    SideEffect {
        // Same Activity cast the tips screen uses; the compat controller takes
        // (Window, View) — U1 item 2 (status/nav icon colour follows the theme).
        val activity = context as? Activity ?: return@SideEffect
        val controller = WindowInsetsControllerCompat(activity.window, view)
        controller.isAppearanceLightStatusBars = !dark
        controller.isAppearanceLightNavigationBars = !dark
    }
    MaterialTheme(
        colorScheme = if (dark) darkScheme(palette) else lightScheme(palette),
        typography = MaterialTheme.typography,
    ) {
        CompositionLocalProvider(LocalPalette provides palette) {
            content()
        }
    }
}