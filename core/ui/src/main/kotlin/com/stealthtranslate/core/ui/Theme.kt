package com.stealthtranslate.core.ui

import android.app.Activity
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat

/** User-selectable theme modes (spec §10: light/dark/AMOLED/custom + Material You). */
enum class ThemeMode { SYSTEM, LIGHT, DARK, AMOLED }

private val LightColors = lightColorScheme(
    primary = Color(0xFF4C5BD4),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFDFE0FF),
    secondary = Color(0xFF5B5D72),
    background = Color(0xFFFBF8FF),
    surface = Color(0xFFFBF8FF),
    surfaceVariant = Color(0xFFE3E1EC),
    error = Color(0xFFB3261E),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFFBAC3FF),
    onPrimary = Color(0xFF242B7A),
    primaryContainer = Color(0xFF363F9E),
    secondary = Color(0xFFC4C5DD),
    background = Color(0xFF14141A),
    surface = Color(0xFF14141A),
    surfaceVariant = Color(0xFF46464F),
    error = Color(0xFFF2B8B5),
)

/** Pure-black surfaces for AMOLED (spec §10). */
private val AmoledColors = DarkColors.copy(
    background = Color.Black,
    surface = Color.Black,
    surfaceVariant = Color(0xFF1C1C22),
)

/**
 * App theme. [dynamic] enables Material You (Android 12+); [mode] selects
 * light/dark/AMOLED; custom accent is applied through [LightColors]/[DarkColors]
 * seeds which the app can regenerate from a user-picked seed color.
 */
@Composable
fun StealthTheme(
    mode: ThemeMode = ThemeMode.SYSTEM,
    dynamic: Boolean = false,
    accentSeed: Color? = null,
    content: @Composable () -> Unit,
) {
    val dark = when (mode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK, ThemeMode.AMOLED -> true
    }
    val context = LocalContext.current
    val base = when {
        dynamic && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
            if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        mode == ThemeMode.AMOLED -> AmoledColors
        dark -> DarkColors
        else -> LightColors
    }
    val colors = if (accentSeed != null && !(dynamic && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)) {
        // Re-derive the scheme from the user's seed via simple recoloring of
        // the primary family (keeps surfaces consistent with the mode).
        if (dark) base.copy(primary = accentSeed, primaryContainer = accentSeed.copy(alpha = 0.35f))
        else base.copy(primary = accentSeed, primaryContainer = accentSeed.copy(alpha = 0.20f))
    } else {
        base
    }

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window ?: return@SideEffect
            WindowCompat.setDecorFitsSystemWindows(window, false)
            val controller = WindowCompat.getInsetsController(window, view)
            controller.isAppearanceLightStatusBars = !dark
            controller.isAppearanceLightNavigationBars = !dark
        }
    }

    MaterialTheme(
        colorScheme = colors,
        typography = Typography(),
        content = content,
    )
}
