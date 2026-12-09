package com.stealthtranslate.app.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import com.stealthtranslate.app.AppContainer
import com.stealthtranslate.core.domain.TranslationPrompt
import com.stealthtranslate.core.model.EngineChoice
import com.stealthtranslate.core.model.EngineKind
import com.stealthtranslate.core.model.Language
import com.stealthtranslate.core.model.Languages
import com.stealthtranslate.core.model.TranslationException
import com.stealthtranslate.core.model.TranslationRequest
import com.stealthtranslate.core.model.TranslationResult
import com.stealthtranslate.core.model.TranslationStyle
import com.stealthtranslate.core.ui.HintText
import com.stealthtranslate.core.ui.SectionCard
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class TranslatorUiState(
    val text: String = "",
    val source: Language? = null,
    val target: Language = defaultTarget(),
    val style: TranslationStyle = TranslationStyle.STANDARD,
    val engine: EngineChoice = EngineChoice.AUTO,
    val glossaryId: String? = null,
    val customInstructions: String = "",
    val busy: Boolean = false,
    val result: TranslationResult? = null,
    val error: String? = null,
    val saved: Boolean = false,
) {
    companion object {
        fun defaultTarget(): Language =
            Languages.find(java.util.Locale.getDefault().language) ?: Languages.SPANISH
    }
}

@Composable
fun TranslatorScreen(
    container: AppContainer,
    initialSharedText: String?,
    modifier: Modifier = Modifier,
) {
    var state by remember {
        mutableStateOf(
            TranslatorUiState(text = initialSharedText?.trim().orEmpty()),
        )
    }
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    val context = androidx.compose.ui.platform.LocalContext.current

    val glossaries = remember {
        runCatching { container.glossaries.all() }.getOrDefault(emptyList())
    }

    // System TTS for the result (spec §9): created on first use, stopped on exit.
    var tts by remember { mutableStateOf<com.stealthtranslate.speech.SystemTts?>(null) }
    androidx.compose.runtime.DisposableEffect(Unit) {
        onDispose { tts?.stop() }
    }
    fun speak(text: String) {
        val engine = tts ?: com.stealthtranslate.speech.SystemTts(
            context,
            object : com.stealthtranslate.speech.SystemTts.Listener {
                override fun onReady() {}
                override fun onEngineMissing() {
                    state = state.copy(error = "Sin motor TTS en el dispositivo")
                }
                override fun onUtteranceDone(utteranceId: String) {}
                override fun onUtteranceError(utteranceId: String) {}
            },
        ).also { tts = it }
        engine.speak(
            text,
            java.util.Locale.forLanguageTag(state.target.code),
            "translator-result-${System.currentTimeMillis()}",
        )
    }

    suspend fun runTranslate() {
        val request = TranslationRequest(
            text = state.text,
            source = state.source,
            target = state.target,
            engine = state.engine,
            style = state.style,
            customInstructions = state.customInstructions,
            glossaryId = state.glossaryId,
        )
        state = state.copy(busy = true, error = null, result = null, saved = false)
        try {
            val result = withContext(Dispatchers.IO) { container.service.translate(request) }
            state = state.copy(busy = false, result = result)
            com.stealthtranslate.app.widget.TranslateWidget.saveLast(
                context,
                request.text,
                result.text,
            )
            if (!container.settings.getBoolean(AppContainer.KEY_INCOGNITO, false)) {
                withContext(Dispatchers.IO) {
                    container.history.add(
                        com.stealthtranslate.core.data.HistoryEntry(
                            id = com.stealthtranslate.core.data.FileHistoryRepository.newId(),
                            timestampMs = System.currentTimeMillis(),
                            sourceCode = (result.detectedSource ?: state.source)?.baseCode ?: "auto",
                            targetCode = state.target.baseCode,
                            input = state.text,
                            output = result.text,
                            engine = result.engineUsed?.name ?: "UNKNOWN",
                        ),
                    )
                }
            }
        } catch (e: TranslationException) {
            state = state.copy(busy = false, error = e.message ?: e.javaClass.simpleName)
        } catch (e: kotlinx.coroutines.CancellationException) {
            state = state.copy(busy = false, error = "Cancelado")
        } catch (e: Exception) {
            state = state.copy(busy = false, error = e.message ?: e.javaClass.simpleName)
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Language row -------------------------------------------------
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            LanguageDropdown(
                label = "Origen",
                selected = state.source,
                includeAuto = true,
                onSelect = { state = state.copy(source = it) },
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = {
                val detected = state.result?.detectedSource ?: state.source
                state = state.copy(source = state.target, target = detected ?: state.target)
            }) {
                Icon(Icons.Filled.SwapHoriz, contentDescription = "Intercambiar")
            }
            LanguageDropdown(
                label = "Destino",
                selected = state.target,
                includeAuto = false,
                onSelect = { lang -> if (lang != null) state = state.copy(target = lang) },
                modifier = Modifier.weight(1f),
            )
        }

        StyleDropdown(
            selected = state.style,
            onSelect = { state = state.copy(style = it) },
        )

        GlossaryDropdown(
            selectedId = state.glossaryId,
            glossaries = glossaries,
            onSelect = { state = state.copy(glossaryId = it) },
        )

        var showInstructions by remember { mutableStateOf(state.customInstructions.isNotEmpty()) }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "Instrucciones personalizadas",
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = { showInstructions = !showInstructions }) {
                Text(if (showInstructions) "Ocultar" else "Añadir")
            }
        }
        if (showInstructions) {
            OutlinedTextField(
                value = state.customInstructions,
                onValueChange = { state = state.copy(customInstructions = it) },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Ej.: usa un tono formal, no cambies los números") },
                minLines = 2,
                enabled = !state.busy,
            )
        }

        EngineChoiceRow(
            selected = state.engine,
            remoteAllowed = container.isHybrid &&
                !container.settings.getBoolean(AppContainer.KEY_OFFLINE_ONLY, true),
            onSelect = { state = state.copy(engine = it) },
        )

        OutlinedTextField(
            value = state.text,
            onValueChange = { state = state.copy(text = it, result = null, error = null) },
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 120.dp, max = 280.dp),
            label = { Text("Texto a traducir") },
            placeholder = { Text("Escribe o pega texto…") },
            supportingText = { Text("${state.text.length} caracteres") },
            enabled = !state.busy,
        )

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = { scope.launch { runTranslate() } },
                enabled = !state.busy && state.text.isNotBlank(),
            ) {
                Icon(Icons.Filled.Send, contentDescription = null)
                Text("  Traducir")
            }
            if (state.busy) {
                OutlinedButton(onClick = { container.service.cancel() }) {
                    Icon(Icons.Filled.Stop, contentDescription = null)
                    Text("  Cancelar")
                }
            }
            OutlinedButton(
                onClick = {
                    state = state.copy(text = "", result = null, error = null)
                },
                enabled = !state.busy && state.text.isNotEmpty(),
            ) {
                Icon(Icons.Filled.Delete, contentDescription = null)
                Text("  Limpiar")
            }
        }

        if (state.busy) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CircularProgressIndicator(modifier = Modifier.padding(4.dp))
                Text("Traduciendo…", style = MaterialTheme.typography.bodyMedium)
            }
        }

        state.error?.let { error ->
            Text(
                text = error,
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodyMedium,
            )
        }

        state.result?.let { result ->
            ResultCard(
                result = result,
                onCopy = {
                    clipboard.setText(AnnotatedString(result.text))
                    state = state.copy(saved = true)
                },
                onSpeak = { speak(result.text) },
            )
        }

        HintText(
            "Los motores locales nunca envían texto fuera del dispositivo. " +
                "El modo remoto solo se usa si lo activas explícitamente en Ajustes.",
        )
    }
}

@Composable
private fun LanguageDropdown(
    label: String,
    selected: Language?,
    includeAuto: Boolean,
    onSelect: (Language?) -> Unit,
    modifier: Modifier = Modifier,
) {
    var open by remember { mutableStateOf(false) }
    val display = selected?.nativeName ?: if (includeAuto) "Detectar" else "—"
    Box(modifier = modifier) {
        OutlinedTextField(
            value = display,
            onValueChange = {},
            readOnly = true,
            label = { Text(label) },
            trailingIcon = {
                IconButton(onClick = { open = true }) {
                    Icon(
                        Icons.Filled.ArrowDropDown,
                        contentDescription = "Abrir lista",
                    )
                }
            },
            modifier = Modifier.fillMaxWidth(),
        )
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            if (includeAuto) {
                DropdownMenuItem(
                    text = { Text("Detectar automáticamente") },
                    onClick = { onSelect(null); open = false },
                )
            }
            Languages.ALL.forEach { lang ->
                DropdownMenuItem(
                    text = { Text("${lang.nativeName} (${lang.code})") },
                    onClick = { onSelect(lang); open = false },
                )
            }
        }
    }
}

@Composable
private fun StyleDropdown(selected: TranslationStyle, onSelect: (TranslationStyle) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        OutlinedTextField(
            value = selected.labelEs,
            onValueChange = {},
            readOnly = true,
            label = { Text("Estilo") },
            trailingIcon = {
                IconButton(onClick = { open = true }) {
                    Icon(
                        Icons.Filled.ArrowDropDown,
                        contentDescription = "Abrir lista",
                    )
                }
            },
            modifier = Modifier.fillMaxWidth(),
        )
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            TranslationStyle.entries.forEach { style ->
                DropdownMenuItem(
                    text = { Text(style.labelEs) },
                    onClick = { onSelect(style); open = false },
                )
            }
        }
    }
}

@Composable
private fun EngineChoiceRow(
    selected: EngineChoice,
    remoteAllowed: Boolean,
    onSelect: (EngineChoice) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("Motor", style = MaterialTheme.typography.labelLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val choices = buildList {
                add(EngineChoice.AUTO to "Auto")
                add(EngineChoice.LOCAL_NMT to "NMT")
                add(EngineChoice.LOCAL_LLM to "LLM")
                if (remoteAllowed) add(EngineChoice.REMOTE to "Remoto")
            }
            choices.forEach { (choice, label) ->
                androidx.compose.material3.FilterChip(
                    selected = selected == choice,
                    onClick = { onSelect(choice) },
                    label = { Text(label) },
                )
            }
        }
        if (selected == EngineChoice.REMOTE) {
            HintText("⚠ El texto saldrá de este dispositivo hacia el proveedor que configuraste.")
        }
    }
}

@Composable
private fun ResultCard(result: TranslationResult, onCopy: () -> Unit, onSpeak: () -> Unit) {
    val clipboard = LocalClipboardManager.current
    val context = androidx.compose.ui.platform.LocalContext.current
    SectionCard(title = "Resultado") {
        Row(verticalAlignment = Alignment.Top) {
            Text(
                text = result.text,
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = {
                clipboard.setText(AnnotatedString(result.text))
                onCopy()
            }) {
                Icon(Icons.Filled.ContentCopy, contentDescription = "Copiar")
            }
            IconButton(onClick = onSpeak) {
                Icon(Icons.Filled.VolumeUp, contentDescription = "Escuchar")
            }
            IconButton(onClick = {
                val send = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(android.content.Intent.EXTRA_TEXT, result.text)
                }
                context.startActivity(android.content.Intent.createChooser(send, "Compartir traducción"))
            }) {
                Icon(Icons.Filled.Share, contentDescription = "Compartir")
            }
        }
        val warnings = buildList {
            result.detectedSource?.let { add("Detectado: ${it.nativeName}") }
            result.pivotedThrough?.let { add("Traducido vía inglés") }
            if (result.warnings.contains(com.stealthtranslate.core.model.WarningCode.REMOTE_PROVIDER_USED)) {
                add("Proveedor remoto usado")
            }
            if (result.warnings.contains(com.stealthtranslate.core.model.WarningCode.STYLE_NOT_SUPPORTED_BY_ENGINE)) {
                add("Estilo no soportado por este motor")
            }
            if (result.warnings.contains(com.stealthtranslate.core.model.WarningCode.GLOSSARY_APPLIED)) {
                add("Glosario aplicado")
            }
            add("${result.durationMs} ms · ${result.wordCount} palabras")
        }
        warnings.forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
    }
}


@Composable
private fun GlossaryDropdown(
    selectedId: String?,
    glossaries: List<com.stealthtranslate.core.domain.Glossary>,
    onSelect: (String?) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    val current = glossaries.firstOrNull { it.id == selectedId }
    Box {
        OutlinedTextField(
            value = current?.name ?: "Sin glosario",
            onValueChange = {},
            readOnly = true,
            label = { Text("Glosario") },
            trailingIcon = {
                IconButton(onClick = { open = true }) {
                    Icon(Icons.Filled.ArrowDropDown, contentDescription = "Abrir lista")
                }
            },
            modifier = Modifier.fillMaxWidth(),
        )
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(
                text = { Text("Sin glosario") },
                onClick = { onSelect(null); open = false },
            )
            glossaries.forEach { g ->
                DropdownMenuItem(
                    text = { Text("${g.name} (${g.sourceLanguage.code}→${g.targetLanguage.code})") },
                    onClick = { onSelect(g.id); open = false },
                )
            }
        }
    }
}
