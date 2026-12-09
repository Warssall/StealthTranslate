package com.stealthtranslate.app.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.stealthtranslate.app.AppContainer
import com.stealthtranslate.app.Biometrics
import com.stealthtranslate.core.data.FileHistoryRepository
import com.stealthtranslate.core.security.PinVerifier
import com.stealthtranslate.core.ui.HintText
import com.stealthtranslate.core.ui.SectionCard
import com.stealthtranslate.core.ui.ThemeMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

@Composable
fun SettingsScreen(
    container: AppContainer,
    onThemeModeChanged: (ThemeMode) -> Unit,
    onDynamicColorChanged: (Boolean) -> Unit,
    onAccentChanged: (String) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val settings = container.settings
    val context = LocalContext.current
    var offlineOnly by remember {
        mutableStateOf(settings.getBoolean(AppContainer.KEY_OFFLINE_ONLY, true))
    }
    var allowRemote by remember {
        mutableStateOf(settings.getBoolean(AppContainer.KEY_ALLOW_REMOTE, false))
    }
    var screenshotGuard by remember {
        mutableStateOf(settings.getBoolean(AppContainer.KEY_SCREENSHOT_GUARD, false))
    }
    var incognito by remember {
        mutableStateOf(settings.getBoolean(AppContainer.KEY_INCOGNITO, false))
    }
    var dynamicColor by remember {
        mutableStateOf(settings.getBoolean(AppContainer.KEY_DYNAMIC_COLOR, true))
    }
    var themeMode by remember {
        mutableStateOf(
            runCatching {
                ThemeMode.valueOf(settings.getString(AppContainer.KEY_THEME_MODE, "SYSTEM") ?: "SYSTEM")
            }.getOrDefault(ThemeMode.SYSTEM),
        )
    }
    var pinEnabled by remember {
        mutableStateOf(settings.getBoolean(AppContainer.KEY_PIN_ENABLED, false))
    }
    val overlayPermissionLauncher = rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult(),
    ) { _ ->
        if (android.provider.Settings.canDrawOverlays(context)) {
            context.startService(
                android.content.Intent(
                    context,
                    com.stealthtranslate.app.overlay.TranslateOverlayService::class.java,
                ),
            )
        }
    }

    var showPinDialog by remember { mutableStateOf(false) }
    var showLog by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        SectionCard(title = "Privacidad y seguridad") {
            ToggleRow(
                title = "Solo modo offline",
                description = "Bloquea cualquier conexión externa y desactiva el modo remoto. " +
                    "Recomendado; activado por defecto.",
                checked = offlineOnly,
            ) { on ->
                offlineOnly = on
                settings.putBoolean(AppContainer.KEY_OFFLINE_ONLY, on)
                if (on) {
                    allowRemote = false
                    settings.putBoolean(AppContainer.KEY_ALLOW_REMOTE, false)
                }
                container.refreshPolicy()
            }
            if (container.isHybrid) {
                ToggleRow(
                    title = "Permitir proveedores remotos (Híbrido)",
                    description = "Solo con «Solo modo offline» desactivado. Cada uso queda registrado " +
                        "en el registro de conexiones SIN tu texto.",
                    checked = allowRemote && !offlineOnly,
                ) { on ->
                    allowRemote = on
                    settings.putBoolean(AppContainer.KEY_ALLOW_REMOTE, on)
                    container.refreshPolicy()
                }
            } else {
                HintText("Tu edición Offline no incluye permiso de internet: nada puede salir del dispositivo.")
            }
            ToggleRow(
                title = "Bloquear capturas de pantalla",
                description = "FLAG_SECURE evita capturas, grabación y vista previa reciente.",
                checked = screenshotGuard,
            ) { on ->
                screenshotGuard = on
                settings.putBoolean(AppContainer.KEY_SCREENSHOT_GUARD, on)
            }
            ToggleRow(
                title = "Modo incógnito",
                description = "No guardar traducciones en el historial.",
                checked = incognito,
            ) { on ->
                incognito = on
                settings.putBoolean(AppContainer.KEY_INCOGNITO, on)
            }
            ToggleRow(
                title = "Bloqueo con PIN",
                description = "Pide PIN al abrir la app (4-8 dígitos, verificación en constante tiempo).",
                checked = pinEnabled,
            ) { on ->
                if (on) {
                    showPinDialog = true
                } else {
                    pinEnabled = false
                    settings.putBoolean(AppContainer.KEY_PIN_ENABLED, false)
                    container.secrets.remove(AppContainer.KEY_PIN_RECORD)
                }
            }
            // Biometric launch gate (only meaningful together with the PIN gate).
            var biometricOn by remember {
                mutableStateOf(settings.getBoolean(AppContainer.KEY_BIOMETRIC_ENABLED, false))
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Desbloqueo con huella/rostro", modifier = Modifier.weight(1f))
                Switch(
                    checked = biometricOn,
                    enabled = pinEnabled && Biometrics.canAuthenticate(context),
                    onCheckedChange = { on ->
                        biometricOn = on
                        settings.putBoolean(AppContainer.KEY_BIOMETRIC_ENABLED, on)
                    },
                )
            }
            if (!Biometrics.canAuthenticate(context)) {
                Text(
                    "El dispositivo no ofrece biometría apta.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }

            // Floating window (SYSTEM_ALERT_WINDOW is requested via system UI).
            OutlinedButton(
                onClick = {
                    if (android.provider.Settings.canDrawOverlays(context)) {
                        context.startService(
                            android.content.Intent(
                                context,
                                com.stealthtranslate.app.overlay.TranslateOverlayService::class.java,
                            ),
                        )
                    } else {
                        overlayPermissionLauncher.launch(
                            android.content.Intent(
                                android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                android.net.Uri.parse("package:${context.packageName}"),
                            ),
                        )
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Abrir ventana flotante") }

            OutlinedButton(onClick = { showLog = true }, modifier = Modifier.fillMaxWidth()) {
                Text("Ver registro de conexiones locales")
            }
        }

        SectionCard(title = "Apariencia") {
            ThemeMode.values().forEach { mode ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(modeLabel(mode), modifier = Modifier.weight(1f))
                    androidx.compose.material3.RadioButton(
                        selected = themeMode == mode,
                        onClick = {
                            themeMode = mode
                            settings.putString(AppContainer.KEY_THEME_MODE, mode.name)
                            onThemeModeChanged(mode)
                        },
                    )
                }
            }
            HorizontalDivider()
            ToggleRow(
                title = "Colores dinámicos (Material You)",
                description = "Paleta extraída del fondo del sistema (Android 12+).",
                checked = dynamicColor,
            ) { on ->
                dynamicColor = on
                settings.putBoolean(AppContainer.KEY_DYNAMIC_COLOR, on)
                onDynamicColorChanged(on)
            }

            // Custom accent (spec §10 "custom"): seed colour for the palette.
            var accentHex by remember {
                mutableStateOf(settings.getString(AppContainer.KEY_ACCENT, "") ?: "")
            }
            Text("Color de acento", style = MaterialTheme.typography.titleSmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val swatches = listOf(
                    "" to MaterialTheme.colorScheme.primary,
                    "#4C5BD4" to androidx.compose.ui.graphics.Color(0xFF4C5BD4),
                    "#00695C" to androidx.compose.ui.graphics.Color(0xFF00695C),
                    "#2E7D32" to androidx.compose.ui.graphics.Color(0xFF2E7D32),
                    "#E65100" to androidx.compose.ui.graphics.Color(0xFFE65100),
                    "#AD1457" to androidx.compose.ui.graphics.Color(0xFFAD1457),
                )
                swatches.forEach { (hex, color) ->
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .padding(3.dp)
                            .clip(androidx.compose.foundation.shape.CircleShape)
                            .background(color)
                            .then(
                                if (accentHex == hex) {
                                    Modifier.border(
                                        2.dp,
                                        MaterialTheme.colorScheme.onSurface,
                                        androidx.compose.foundation.shape.CircleShape,
                                    )
                                } else {
                                    Modifier
                                },
                            )
                            .clickable {
                                accentHex = hex
                                onAccentChanged(hex)
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        if (hex.isEmpty()) {
                            Text("A", color = androidx.compose.ui.graphics.Color.White, style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }
        }

        SectionCard(title = "Sobre StealthTranslate") {
            Text(
                "Sin cuentas, sin telemetría, sin analítica, sin publicidad y sin Google Play Services. " +
                    "El modo offline funciona sin conexión en GrapheneOS y LineageOS.",
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                "Licencia Apache-2.0 · Códigos fuente en github.com/Warssall/StealthTranslate",
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }

    if (showPinDialog) {
        PinDialog(
            onConfirmed = { pin ->
                showPinDialog = false
                // PBKDF2 at 600k iterations — never on the main thread.
                scope.launch {
                    val record = withContext(Dispatchers.IO) { PinVerifier().create(pin) }
                    val json = JSONObject()
                        .put("salt", record.saltHex)
                        .put("verifier", record.verifierHex)
                        .put("iters", record.iterations)
                        .toString()
                    container.secrets.put(AppContainer.KEY_PIN_RECORD, json)
                    pinEnabled = true
                    settings.putBoolean(AppContainer.KEY_PIN_ENABLED, true)
                }
            },
            onDismiss = { showPinDialog = false },
        )
    }

    if (showLog) {
        val entries = remember {
            runCatching { container.connectionLog.recent(50) }.getOrDefault(emptyList())
        }
        AlertDialog(
            onDismissRequest = { showLog = false },
            title = { Text("Registro de conexiones") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (entries.isEmpty()) {
                        Text("Sin registros: no se ha intentado ninguna conexión externa.")
                    } else {
                        entries.takeLast(50).reversed().forEach { e ->
                            Text(
                                "${e.engine} · ↑${e.bytesOut} B ↓${e.bytesIn} B · " +
                                    "${e.durationMs} ms · ${e.outcome}",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                    HintText("Los contenidos de tus textos NUNCA se registran aquí.")
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch {
                        withContext(Dispatchers.IO) { container.connectionLog.clear() }
                        showLog = false
                    }
                }) { Text("Borrar registro") }
            },
            dismissButton = { TextButton(onClick = { showLog = false }) { Text("Cerrar") } },
        )
    }
}

private fun modeLabel(mode: ThemeMode): String = when (mode) {
    ThemeMode.SYSTEM -> "Sistema"
    ThemeMode.LIGHT -> "Claro"
    ThemeMode.DARK -> "Oscuro"
    ThemeMode.AMOLED -> "Oscuro (AMOLED)"
}

@Composable
private fun ToggleRow(title: String, description: String, checked: Boolean, onChecked: (Boolean) -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f))
        }
        Switch(checked = checked, onCheckedChange = onChecked)
    }
}

@Composable
private fun PinDialog(onConfirmed: (pin: String) -> Unit, onDismiss: () -> Unit) {
    var first by remember { mutableStateOf("") }
    var second by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Establecer PIN") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = first, onValueChange = {
                    first = it.filter(Char::isDigit).take(8); error = null
                }, label = { Text("PIN (4-8 dígitos)") }, singleLine = true)
                OutlinedTextField(value = second, onValueChange = {
                    second = it.filter(Char::isDigit).take(8); error = null
                }, label = { Text("Repite el PIN") }, singleLine = true)
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            Button(onClick = {
                when {
                    first.length < 4 -> error = "Mínimo 4 dígitos"
                    first != second -> error = "Los PIN no coinciden"
                    else -> onConfirmed(first)
                }
            }) { Text("Guardar") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}
