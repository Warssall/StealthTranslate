package com.stealthtranslate.app.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import com.stealthtranslate.app.AppContainer
import com.stealthtranslate.core.model.EngineChoice
import com.stealthtranslate.core.model.Languages
import com.stealthtranslate.core.model.Language
import com.stealthtranslate.core.model.TranslationRequest
import com.stealthtranslate.core.model.TranslationStyle
import com.stealthtranslate.core.ui.HintText
import com.stealthtranslate.documents.DocumentPipeline
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Document translation (spec §6): pick any supported file, extract the
 * translatable units, translate them through the SAME local-first service as
 * the text tab, rebuild the container and save it back through SAF. The
 * original file is never modified.
 */
@Composable
fun DocumentsScreen(container: AppContainer, modifier: Modifier = Modifier) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    var fileName by remember { mutableStateOf<String?>(null) }
    var fileBytes by remember { mutableStateOf<ByteArray?>(null) }
    var unitCount by remember { mutableStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf<Float?>(null) }
    var status by remember { mutableStateOf<String?>(null) }
    var rebuilt by remember { mutableStateOf<Pair<String, ByteArray>?>(null) }

    var sourceLang by remember { mutableStateOf<Language?>(null) } // null = autodetect
    var targetLang by remember { mutableStateOf(Languages.ENGLISH) }
    var glossaryId by remember { mutableStateOf<String?>(null) }

    val openLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            busy = true
            status = null
            rebuilt = null
            progress = null
            try {
                val name = uri.lastPathSegment?.substringAfterLast('/') ?: "documento"
                val bytes = withContext(Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                        ?: throw java.io.IOException("No se pudo leer el archivo")
                }
                val extracted = withContext(Dispatchers.IO) {
                    DocumentPipeline.extract(name, bytes)
                }
                fileName = name
                fileBytes = bytes
                unitCount = extracted.units.size
                status = "${extracted.units.size} unidades extraídas de $name"
            } catch (e: Exception) {
                status = "Error al leer: ${e.message}"
                fileName = null
                fileBytes = null
                unitCount = 0
            } finally {
                busy = false
            }
        }
    }

    var pendingSave by remember { mutableStateOf<Pair<String, ByteArray>?>(null) }
    val saveLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("*/*"),
    ) { uri: Uri? ->
        val data = pendingSave ?: return@rememberLauncherForActivityResult
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(data.second)
                    } ?: throw java.io.IOException("No se pudo escribir el destino")
                }
                status = "Guardado: ${data.first}"
            } catch (e: Exception) {
                status = "Error al guardar: ${e.message}"
            } finally {
                pendingSave = null
                rebuilt = null
            }
        }
    }

    Column(
        modifier = modifier.fillMaxSize().padding(16.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Documentos", style = MaterialTheme.typography.headlineSmall)
        HintText(
            "PDF, DOCX, TXT, MD, HTML, ODT, EPUB, SRT, VTT, CSV, PPTX y XLSX. " +
                "Se traducen las unidades de texto y se reconstruye el archivo; " +
                "el original nunca se modifica.",
        )

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            LanguageSelect(
                label = "Origen",
                selected = sourceLang,
                includeAuto = true,
                onSelect = { sourceLang = it },
                modifier = Modifier.weight(1f),
            )
            LanguageSelect(
                label = "Destino",
                selected = targetLang,
                includeAuto = false,
                onSelect = { targetLang = it ?: Languages.ENGLISH },
                modifier = Modifier.weight(1f),
            )
        }

        val glossaries = remember(glossaryId) {
            runCatching { container.glossaries.all() }.getOrDefault(emptyList())
        }
        if (glossaries.isNotEmpty()) {
            GlossarySelect(
                selectedId = glossaryId,
                glossaries = glossaries,
                onSelect = { glossaryId = it },
            )
        }

        OutlinedButton(
            onClick = { openLauncher.launch(arrayOf("*/*")) },
            enabled = !busy,
            modifier = Modifier.fillMaxWidth(),
        ) { Text("Elegir documento…") }

        fileName?.let {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(it, style = MaterialTheme.typography.titleSmall)
                    Text("$unitCount unidades", style = MaterialTheme.typography.bodySmall)
                    Button(
                        onClick = {
                            val bytes = fileBytes ?: return@Button
                            val name = fileName ?: return@Button
                            busy = true
                            progress = null
                            rebuilt = null
                            scope.launch {
                                try {
                                    val extracted = withContext(Dispatchers.IO) {
                                        DocumentPipeline.extract(name, bytes)
                                    }
                                    val translations = ArrayList<String>(extracted.units.size)
                                    extracted.units.forEachIndexed { i, unit ->
                                        val translated = if (unit.text.isBlank()) {
                                            unit.text
                                        } else {
                                            val result = container.service.translate(
                                                TranslationRequest(
                                                    text = unit.text,
                                                    source = sourceLang,
                                                    target = targetLang,
                                                    engine = EngineChoice.AUTO,
                                                    style = TranslationStyle.STANDARD,
                                                    glossaryId = glossaryId,
                                                ),
                                            )
                                            result.text
                                        }
                                        translations.add(translated)
                                        progress = (i + 1f) / extracted.units.size
                                    }
                                    val out = withContext(Dispatchers.IO) {
                                        DocumentPipeline.apply(extracted, translations)
                                    }
                                    rebuilt = name to out.bytes
                                    status = "Traducidas ${out.replacedUnits} unidades" +
                                        if (out.warnings.isEmpty()) "" else
                                            " · Aviso: ${out.warnings.first()}"
                                } catch (e: Exception) {
                                    status = "Fallo: ${e.message}"
                                } finally {
                                    busy = false
                                    progress = null
                                }
                            }
                        },
                        enabled = !busy && unitCount > 0,
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Traducir documento") }

                    if (busy && progress != null) {
                        LinearProgressIndicator(
                            progress = { progress ?: 0f },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }

        rebuilt?.let { (name, bytes) ->
            OutlinedButton(
                onClick = {
                    pendingSave = name to bytes
                    saveLauncher.launch(name)
                },
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Guardar copia traducida…") }
        }

        status?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
    }
}

@Composable
private fun LanguageSelect(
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
                androidx.compose.material3.IconButton(onClick = { open = true }) {
                    Icon(Icons.Filled.ArrowDropDown, contentDescription = "Abrir lista")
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
private fun GlossarySelect(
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
                androidx.compose.material3.IconButton(onClick = { open = true }) {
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
                    text = { Text(g.name) },
                    onClick = { onSelect(g.id); open = false },
                )
            }
        }
    }
}
