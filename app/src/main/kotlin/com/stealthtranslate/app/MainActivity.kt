package com.stealthtranslate.app

import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.view.WindowCompat
import androidx.fragment.app.FragmentActivity
import com.stealthtranslate.core.ui.StealthTheme
import com.stealthtranslate.core.ui.ThemeMode

/**
 * Single activity (FragmentActivity for BiometricPrompt compatibility).
 * Handles the share-intent entry point, the screenshot guard (FLAG_SECURE)
 * and hosts the Compose UI.
 */
class MainActivity : FragmentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val container = appContainer

        // Screenshot/screen-recording guard (spec §12).
        applyScreenshotGuard(container)

        WindowCompat.setDecorFitsSystemWindows(window, false)

        val sharedText = extractSharedText(intent)

        setContent {
            val settings = container.settings
            var themeMode by remember {
                mutableStateOf(
                    runCatching { ThemeMode.valueOf(settings.getString(AppContainer.KEY_THEME_MODE, "SYSTEM") ?: "SYSTEM") }
                        .getOrDefault(ThemeMode.SYSTEM),
                )
            }
            var dynamicColor by remember {
                mutableStateOf(settings.getBoolean(AppContainer.KEY_DYNAMIC_COLOR, true))
            }
            var accentHex by remember {
                mutableStateOf(settings.getString(AppContainer.KEY_ACCENT, "") ?: "")
            }

            StealthTheme(
                mode = themeMode,
                dynamic = dynamicColor,
                accentSeed = accentHex
                    .takeIf { it.length == 7 && it.startsWith("#") }
                    ?.let { hex ->
                        androidx.compose.ui.graphics.Color(
                            android.graphics.Color.parseColor(hex),
                        )
                    },
            ) {
                AppRoot(
                    container = container,
                    initialSharedText = sharedText,
                    onThemeModeChanged = { mode ->
                        themeMode = mode
                        settings.putString(AppContainer.KEY_THEME_MODE, mode.name)
                    },
                    onDynamicColorChanged = { on ->
                        dynamicColor = on
                        settings.putBoolean(AppContainer.KEY_DYNAMIC_COLOR, on)
                    },
                    onAccentChanged = { hex ->
                        accentHex = hex
                        settings.putString(AppContainer.KEY_ACCENT, hex)
                    },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // Share-intent while running: hand the text to the root via a fresh
        // content pass (singleTask launch mode delivers here).
        setIntent(intent)
        recreate()
    }

    override fun onResume() {
        super.onResume()
        applyScreenshotGuard(appContainer)
    }

    private fun applyScreenshotGuard(container: AppContainer) {
        val guard = container.settings.getBoolean(AppContainer.KEY_SCREENSHOT_GUARD, false)
        if (guard) {
            window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
    }

    private fun extractSharedText(intent: Intent?): String? {
        if (intent == null) return null
        if (intent.action == Intent.ACTION_SEND && intent.type?.startsWith("text/") == true) {
            return intent.getStringExtra(Intent.EXTRA_TEXT)
        }
        if (intent.action == Intent.ACTION_VIEW) {
            intent.data?.getQueryParameter("text")?.let { return it }
            intent.getStringExtra("text")?.let { return it }
        }
        return null
    }
}
