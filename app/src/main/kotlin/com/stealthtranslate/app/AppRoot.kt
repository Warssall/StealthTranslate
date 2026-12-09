package com.stealthtranslate.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Book
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.input.PasswordVisualTransformation
import com.stealthtranslate.core.ui.ThemeMode
import com.stealthtranslate.app.screens.LibraryScreen
import com.stealthtranslate.app.screens.SettingsScreen
import com.stealthtranslate.app.screens.TranslatorScreen

private enum class Dest(val label: String, val icon: ImageVector) {
    TRANSLATOR("Traducir", Icons.Filled.Translate),
    DOCUMENTS("Docs", Icons.Filled.Description),
    CONVERSATION("Voz", Icons.Filled.Mic),
    OCR("OCR", Icons.Filled.PhotoCamera),
    LIBRARY("Biblioteca", Icons.Filled.Book),
    SETTINGS("Ajustes", Icons.Filled.Settings),
}

@Composable
fun AppRoot(
    container: AppContainer,
    initialSharedText: String?,
    onThemeModeChanged: (ThemeMode) -> Unit,
    onDynamicColorChanged: (Boolean) -> Unit,
    onAccentChanged: (String) -> Unit,
) {
    var dest by rememberSaveable { mutableStateOf(Dest.TRANSLATOR.name) }
    // Text handed over from the OCR tab to the translator (consumed once).
    var pendingOcr by remember { mutableStateOf<String?>(null) }
    val current = remember(dest) { Dest.valueOf(dest) }

    // Launch PIN gate (spec §12): verified before any content is shown.
    val pinRecord = remember {
        runCatching {
            val raw = container.secrets.get(AppContainer.KEY_PIN_RECORD) ?: return@runCatching null
            val o = org.json.JSONObject(raw)
            com.stealthtranslate.core.security.PinVerifier.PinRecord(
                saltHex = o.getString("salt"),
                verifierHex = o.getString("verifier"),
                iterations = o.getInt("iters"),
            )
        }.getOrNull()
    }
    val requirePin = container.settings.getBoolean(AppContainer.KEY_PIN_ENABLED, false) && pinRecord != null
    var unlocked by rememberSaveable { mutableStateOf(!requirePin) }
    if (!unlocked && pinRecord != null) {
        val context = LocalContext.current
        val bioEnabled = container.settings.getBoolean(AppContainer.KEY_BIOMETRIC_ENABLED, false) &&
            Biometrics.canAuthenticate(context)
        val launchBiometric: () -> Unit = {
            val activity = context as? androidx.fragment.app.FragmentActivity
            if (activity != null) {
                Biometrics.prompt(activity, onSucceeded = { unlocked = true }, onFailed = { })
            }
        }
        if (bioEnabled) {
            androidx.compose.runtime.LaunchedEffect(Unit) { launchBiometric() }
        }
        PinGate(
            record = pinRecord,
            onUnlocked = { unlocked = true },
            biometricAvailable = bioEnabled,
            onBiometric = launchBiometric,
        )
        return
    }

    Scaffold(
        bottomBar = {
            NavigationBar {
                Dest.entries.forEach { d ->
                    NavigationBarItem(
                        selected = current == d,
                        onClick = { dest = d.name },
                        icon = { Icon(d.icon, contentDescription = d.label) },
                        label = { Text(d.label) },
                    )
                }
            }
        },
    ) { padding ->
        // Phone + tablet (spec §10): cap the content column and centre it
        // on wide screens instead of stretching controls across the panel.
        Box(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentAlignment = Alignment.TopCenter,
        ) {
            Box(
                modifier = Modifier
                    .widthIn(max = 760.dp)
                    .fillMaxSize(),
            ) {
                when (current) {
                    Dest.TRANSLATOR -> {
                        val seeded = pendingOcr ?: initialSharedText
                        androidx.compose.runtime.LaunchedEffect(Unit) { pendingOcr = null }
                        TranslatorScreen(
                            container = container,
                            initialSharedText = seeded,
                        )
                    }
                    Dest.DOCUMENTS -> com.stealthtranslate.app.screens.DocumentsScreen(container)
                    Dest.CONVERSATION -> com.stealthtranslate.app.screens.ConversationScreen(container)
                    Dest.OCR -> com.stealthtranslate.app.screens.OcrScreen(
                        container = container,
                        onUseText = { text ->
                            pendingOcr = text
                            dest = Dest.TRANSLATOR.name
                        },
                    )
                    Dest.LIBRARY -> LibraryScreen(container = container)
                    Dest.SETTINGS -> SettingsScreen(
                        container = container,
                        onThemeModeChanged = onThemeModeChanged,
                        onDynamicColorChanged = onDynamicColorChanged,
                        onAccentChanged = onAccentChanged,
                    )
                }
            }
        }
    }
}


@Composable
private fun PinGate(
    record: com.stealthtranslate.core.security.PinVerifier.PinRecord,
    onUnlocked: () -> Unit,
    modifier: Modifier = Modifier,
    biometricAvailable: Boolean = false,
    onBiometric: () -> Unit = {},
) {
    var pin by remember { mutableStateOf("") }
    var error by remember { mutableStateOf(false) }
    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("StealthTranslate", style = MaterialTheme.typography.headlineSmall)
        Spacer(modifier = Modifier.height(16.dp))
        OutlinedTextField(
            value = pin,
            onValueChange = { pin = it.filter(Char::isDigit).take(8); error = false },
            label = { Text("PIN") },
            singleLine = true,
            isError = error,
            visualTransformation = PasswordVisualTransformation(),
        )
        if (error) {
            Text("PIN incorrecto", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }
        Spacer(modifier = Modifier.height(16.dp))
        Button(
            onClick = {
                if (com.stealthtranslate.core.security.PinVerifier().verify(pin, record)) {
                    onUnlocked()
                } else {
                    error = true
                    pin = ""
                }
            },
        ) { Text("Desbloquear") }
        if (biometricAvailable) {
            Spacer(modifier = Modifier.height(8.dp))
            OutlinedButton(onClick = onBiometric, modifier = Modifier.fillMaxWidth()) {
                Text("Usar huella/rostro")
            }
        }
    }
}
