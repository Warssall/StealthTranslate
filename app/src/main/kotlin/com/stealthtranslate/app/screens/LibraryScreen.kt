package com.stealthtranslate.app.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.stealthtranslate.app.AppContainer
import com.stealthtranslate.core.data.FavoriteEntry
import com.stealthtranslate.core.data.HistoryEntry
import com.stealthtranslate.core.domain.Glossary
import com.stealthtranslate.core.domain.GlossaryEntry
import com.stealthtranslate.core.model.ModelDescriptor
import com.stealthtranslate.core.ui.EmptyState
import com.stealthtranslate.core.ui.HintText
import com.stealthtranslate.modelmanager.Catalog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.security.MessageDigest

@Composable
fun LibraryScreen(container: AppContainer, modifier: Modifier = Modifier) {
    var tab by remember { mutableIntStateOf(0) }
    val tabs = listOf("Modelos", "Historial", "Favoritos", "Glosarios")

    Column(modifier = modifier.fillMaxSize()) {
        TabRow(selectedTabIndex = tab) {
            tabs.forEachIndexed { i, title ->
                Tab(selected = tab == i, onClick = { tab = i }, text = { Text(title) })
            }
        }
        when (tab) {
            0 -> ModelsTab(container)
            1 -> HistoryTab(container)
            2 -> FavoritesTab(container)
            3 -> GlossariesTab(container)
        }
    }
}

/* -------------------------------------------------------------- Modelos */

private fun sha256Hex(bytes: ByteArray): String =
    MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

@Composable
private fun ModelsTab(container: AppContainer) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var message by remember { mutableStateOf<String?>(null) }
    var busyId by remember { mutableStateOf<String?>(null) }
    var progress by remember { mutableStateOf<Float?>(null) }
    var refresh by remember { mutableIntStateOf(0) }

    // One row per descriptor (several routes share the same files).
    val descriptors: List<Pair<ModelDescriptor, Catalog.Route>> = remember {
        val seen = HashSet<String>()
        buildList {
            for (route in container.catalog.routes) {
                if (seen.add(route.descriptor.id)) add(route.descriptor to route)
            }
        }
    }

    val installedPairs = remember(refresh) {
        runCatching { container.modelInstaller.installedModels().installedNmtPairs() }
            .getOrDefault(emptySet())
    }

    // SAF: import complete packs (.traineddata/.spm/.gz as named in the catalog).
    val packLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris: List<Uri> ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        scope.launch {
            message = null
            try {
                val picked: Map<String, ByteArray> = withContext(Dispatchers.IO) {
                    uris.mapNotNull { uri ->
                        val name = uri.lastPathSegment?.substringAfterLast('/') ?: return@mapNotNull null
                        val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                            ?: return@mapNotNull null
                        name to bytes
                    }.toMap()
                }
                if (picked.isEmpty()) {
                    message = "No se pudo leer ningún archivo"
                    return@launch
                }
                val byName = descriptors.firstOrNull { (d, _) ->
                    d.artifacts.isNotEmpty() && d.artifacts.all { picked.containsKey(it.fileName) }
                }
                val byHash = byName ?: descriptors.firstOrNull { (d, _) ->
                    d.artifacts.isNotEmpty() && d.artifacts.all { a ->
                        val sha = a.sha256 ?: return@firstOrNull false
                        picked.values.any { sha256Hex(it).equals(sha, ignoreCase = true) }
                    }
                }
                val target = byHash?.first
                if (target == null) {
                    message = "Los archivos elegidos no forman un paquete completo del catálogo"
                    return@launch
                }
                val files = target.artifacts.mapNotNull { a ->
                    picked[a.fileName]?.let { a.fileName to it }
                        ?: picked.entries.firstOrNull { sha256Hex(it.value).equals(a.sha256, true) }
                            ?.let { a.fileName to it.value }
                }.toMap()
                withContext(Dispatchers.IO) {
                    container.modelInstaller.installFromFiles(target, files)
                }
                message = "Instalado: ${target.displayName}"
                refresh++
            } catch (e: Exception) {
                message = "Error al importar: ${e.message}"
            } finally {
                busyId = null
                progress = null
            }
        }
    }

    // GGUF import (Modo 2): copy into app storage and mark active.
    val ggufLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris: List<Uri> ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        scope.launch {
            try {
                val uri = uris.first()
                val name = uri.lastPathSegment?.substringAfterLast('/') ?: "model.gguf"
                val dest = java.io.File(container.root, "llm/$name")
                dest.parentFile?.mkdirs()
                withContext(Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        dest.outputStream().use { output -> input.copyTo(output) }
                    } ?: throw java.io.IOException("No se pudo leer el archivo")
                    container.settings.putString(AppContainer.KEY_LLM_PATH, dest.absolutePath)
                }
                container.refreshPolicy()
                message = "GGUF activo: $name"
                refresh++
            } catch (e: Exception) {
                message = "Error al importar GGUF: ${e.message}"
            }
        }
    }

    val offlineOnly = container.settings.getBoolean(AppContainer.KEY_OFFLINE_ONLY, true)
    val canDownload = container.isHybrid && !offlineOnly

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            Text("Paquetes de traducción (NMT)", style = MaterialTheme.typography.titleMedium)
            HintText(
                "Ninguna descarga es automática: pulsa para instalar o importa archivos. " +
                    "La verificación SHA-256 es obligatoria.",
            )
        }
        items(descriptors, key = { it.first.id }) { (descriptor, route) ->
            val installed = installedPairs.contains(route.source to route.target) ||
                installedPairs.contains(route.target to route.source)
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(descriptor.displayName, style = MaterialTheme.typography.bodyLarge)
                            Text(
                                "${route.source} → ${route.target} · " +
                                    "RAM≈${descriptor.recommendedRamBytes / (1024 * 1024)} MB · " +
                                    descriptor.license,
                                style = MaterialTheme.typography.bodySmall,
                            )
                            val extras = listOfNotNull(
                                descriptor.speedHint?.let { "Velocidad: $it" },
                                descriptor.qualityHint?.let { "Calidad: $it" },
                                descriptor.provenance.takeIf { it.isNotBlank() }?.let { "Origen: $it" },
                            )
                            if (extras.isNotEmpty()) {
                                Text(
                                    extras.joinToString(" · "),
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                        }
                        if (installed) {
                            Text(
                                "✓ instalado",
                                color = MaterialTheme.colorScheme.primary,
                                style = MaterialTheme.typography.labelMedium,
                            )
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (installed) {
                            OutlinedButton(
                                onClick = {
                                    scope.launch {
                                        withContext(Dispatchers.IO) {
                                            container.modelInstaller.uninstall(descriptor)
                                        }
                                        message = "Desinstalado: ${descriptor.displayName}"
                                        refresh++
                                    }
                                },
                                enabled = busyId == null,
                            ) { Text("Desinstalar") }
                        } else {
                            if (canDownload) {
                                Button(
                                    onClick = {
                                        busyId = descriptor.id
                                        progress = null
                                        scope.launch {
                                            try {
                                                withContext(Dispatchers.IO) {
                                                    container.modelInstaller.installByDownload(descriptor) { p ->
                                                        progress = p
                                                    }
                                                }
                                                message = "Instalado: ${descriptor.displayName}"
                                                refresh++
                                            } catch (e: Exception) {
                                                message = "Fallo: ${e.message}"
                                            } finally {
                                                busyId = null
                                                progress = null
                                            }
                                        }
                                    },
                                    enabled = busyId == null,
                                ) { Text("Descargar") }
                            }
                            OutlinedButton(
                                onClick = { packLauncher.launch(arrayOf("*/*")) },
                                enabled = busyId == null,
                            ) { Text("Importar") }
                        }
                    }
                    if (busyId == descriptor.id && progress != null) {
                        LinearProgressIndicator(
                            progress = { progress ?: 0f },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }
        item {
            HorizontalDivider()
            Text("Modelos locales de texto (GGUF)", style = MaterialTheme.typography.titleMedium)
            val activePath = container.settings.getString(AppContainer.KEY_LLM_PATH, "") ?: ""
            Text(
                if (activePath.isBlank()) {
                    "Ningún GGUF activo. Importa uno para usar el Modo 2 (llama.cpp)."
                } else {
                    "Activo: $activePath"
                },
                style = MaterialTheme.typography.bodySmall,
            )
            OutlinedButton(
                onClick = { ggufLauncher.launch(arrayOf("application/octet-stream", "*/*")) },
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Importar GGUF…") }

            // LLM runtime config (spec §3): context, threads, GPU layers.
            var ctxText by remember {
                mutableStateOf(
                    container.settings.getInt(AppContainer.KEY_LLM_CTX, 4096).toString(),
                )
            }
            var thrText by remember {
                mutableStateOf(
                    container.settings.getInt(AppContainer.KEY_LLM_THREADS, 0).toString(),
                )
            }
            var gpuText by remember {
                mutableStateOf(
                    container.settings.getInt(AppContainer.KEY_LLM_GPU_LAYERS, 0).toString(),
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = ctxText,
                    onValueChange = { ctxText = it.filter(Char::isDigit).take(6) },
                    label = { Text("Contexto") },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                OutlinedTextField(
                    value = thrText,
                    onValueChange = { thrText = it.filter(Char::isDigit).take(3) },
                    label = { Text("Hilos (0=auto)") },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                OutlinedTextField(
                    value = gpuText,
                    onValueChange = { gpuText = it.filter(Char::isDigit).take(2) },
                    label = { Text("Capas GPU") },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
            }
            Button(
                onClick = {
                    container.settings.putInt(
                        AppContainer.KEY_LLM_CTX,
                        (ctxText.toIntOrNull() ?: 4096).coerceIn(512, 131072),
                    )
                    container.settings.putInt(
                        AppContainer.KEY_LLM_THREADS,
                        (thrText.toIntOrNull() ?: 0).coerceIn(0, 64),
                    )
                    container.settings.putInt(
                        AppContainer.KEY_LLM_GPU_LAYERS,
                        (gpuText.toIntOrNull() ?: 0).coerceIn(0, 99),
                    )
                    // Reload the engine with the new config on next use.
                    container.refreshPolicy()
                    message = "Configuración del LLM aplicada."
                },
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Aplicar configuración del LLM") }
            HintText(
                "Capas GPU > 0 requiere un modelo con soporte Vulkan/CLB en tu " +
                    "dispositivo; si el modelo no carga, vuelve a 0.",
            )
        }
        message?.let { item { Text(it, color = MaterialTheme.colorScheme.primary) } }
    }
}

/* ------------------------------------------------------------- Historial */

@Composable
private fun HistoryTab(container: AppContainer) {
    val scope = rememberCoroutineScope()
    var entries by remember { mutableStateOf(emptyList<HistoryEntry>()) }
    var loaded by remember { mutableStateOf(false) }
    androidx.compose.runtime.LaunchedEffect(loaded) {
        if (!loaded) {
            entries = withContext(Dispatchers.IO) {
                runCatching { container.history.recent(100) }.getOrDefault(emptyList())
            }
            loaded = true
        }
    }

    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            OutlinedButton(
                onClick = {
                    scope.launch {
                        withContext(Dispatchers.IO) { container.history.clear() }
                        entries = emptyList()
                    }
                },
                enabled = entries.isNotEmpty(),
                modifier = Modifier.weight(1f),
            ) { Text("Borrar todo") }
        }
        if (entries.isEmpty()) {
            EmptyState("Sin historial (o modo incógnito activado).")
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(entries, key = { it.id }) { e ->
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                "${e.sourceCode} → ${e.targetCode} · ${e.engine}",
                                style = MaterialTheme.typography.labelSmall,
                            )
                            Text(e.input, style = MaterialTheme.typography.bodySmall, maxLines = 2)
                            Text(e.output, style = MaterialTheme.typography.bodyMedium, maxLines = 3)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                TextButton(onClick = {
                                    scope.launch { withContext(Dispatchers.IO) { container.history.delete(e.id) } }
                                    entries = entries.filterNot { it.id == e.id }
                                }) { Text("Borrar") }
                                TextButton(onClick = {
                                    scope.launch {
                                        withContext(Dispatchers.IO) {
                                            container.favorites.add(
                                                FavoriteEntry(
                                                    id = java.util.UUID.randomUUID().toString(),
                                                    timestampMs = System.currentTimeMillis(),
                                                    sourceCode = e.sourceCode,
                                                    targetCode = e.targetCode,
                                                    input = e.input,
                                                    output = e.output,
                                                ),
                                            )
                                        }
                                    }
                                }) { Text("Guardar") }
                            }
                        }
                    }
                }
            }
        }
    }
}

/* ------------------------------------------------------------- Favoritos */

@Composable
private fun FavoritesTab(container: AppContainer) {
    val scope = rememberCoroutineScope()
    var entries by remember { mutableStateOf(emptyList<com.stealthtranslate.core.data.FavoriteEntry>()) }
    var loaded by remember { mutableStateOf(false) }
    androidx.compose.runtime.LaunchedEffect(loaded) {
        if (!loaded) {
            entries = withContext(Dispatchers.IO) {
                runCatching { container.favorites.all() }.getOrDefault(emptyList())
            }
            loaded = true
        }
    }

    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        Text(
            "Guardadas desde el historial",
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(bottom = 8.dp),
        )
        if (entries.isEmpty()) {
            EmptyState("Sin favoritos todavía. Guarda traducciones desde la pestaña Historial.")
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(entries, key = { it.id }) { e ->
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    "${e.sourceCode} → ${e.targetCode}",
                                    style = MaterialTheme.typography.labelSmall,
                                    modifier = Modifier.weight(1f),
                                )
                                TextButton(onClick = {
                                    scope.launch {
                                        withContext(Dispatchers.IO) { container.favorites.remove(e.id) }
                                    }
                                    entries = entries.filterNot { it.id == e.id }
                                }) { Text("Quitar") }
                            }
                            Text(e.input, style = MaterialTheme.typography.bodySmall, maxLines = 2)
                            Text(e.output, style = MaterialTheme.typography.bodyMedium, maxLines = 4)
                        }
                    }
                }
            }
        }
    }
}

/* ------------------------------------------------------------ Glosarios */

@Composable
private fun GlossariesTab(container: AppContainer) {
    val scope = rememberCoroutineScope()
    var list by remember { mutableStateOf(emptyList<Glossary>()) }
    var loaded by remember { mutableStateOf(false) }
    var showCreate by remember { mutableStateOf(false) }
    androidx.compose.runtime.LaunchedEffect(loaded) {
        if (!loaded) {
            list = withContext(Dispatchers.IO) {
                runCatching { container.glossaries.all() }.getOrDefault(emptyList())
            }
            loaded = true
        }
    }

    Column(modifier = Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = { showCreate = true }, modifier = Modifier.fillMaxWidth()) {
            Text("Nuevo glosario")
        }
        if (list.isEmpty()) {
            EmptyState("Sin glosarios. Los términos protegidos no se traducen (nombre propio, marca…).")
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(list, key = { it.id }) { g ->
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(g.name, modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                                TextButton(onClick = {
                                    scope.launch { withContext(Dispatchers.IO) { container.glossaries.delete(g.id) } }
                                    list = list.filterNot { it.id == g.id }
                                }) { Text("Borrar") }
                            }
                            Text(
                                "${g.sourceLanguage.code} → ${g.targetLanguage.code} · ${g.entries.size} términos",
                                style = MaterialTheme.typography.bodySmall,
                            )
                            g.entries.take(5).forEach {
                                Text("${it.source} → ${it.target}", style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            }
        }
    }

    if (showCreate) {
        CreateGlossaryDialog(
            onDismiss = { showCreate = false },
            onCreate = { name, src, tgt, lines ->
                scope.launch {
                    val created = withContext(Dispatchers.IO) {
                        val entries = lines.mapNotNull { line ->
                            val idx = line.indexOf('=')
                            if (idx <= 0) null
                            else GlossaryEntry(
                                source = line.substring(0, idx).trim(),
                                target = line.substring(idx + 1).trim(),
                            )
                        }.filter { it.source.isNotBlank() && it.target.isNotBlank() }
                        val glossary = Glossary(
                            id = java.util.UUID.randomUUID().toString(),
                            name = name,
                            sourceLanguage = com.stealthtranslate.core.model.Languages.find(src)
                                ?: com.stealthtranslate.core.model.Languages.SPANISH,
                            targetLanguage = com.stealthtranslate.core.model.Languages.find(tgt)
                                ?: com.stealthtranslate.core.model.Languages.ENGLISH,
                            entries = entries,
                        )
                        container.glossaries.save(glossary)
                        glossary
                    }
                    list = list + created
                    showCreate = false
                }
            },
        )
    }
}

@Composable
private fun CreateGlossaryDialog(
    onDismiss: () -> Unit,
    onCreate: (name: String, source: String, target: String, lines: List<String>) -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var source by remember { mutableStateOf("es") }
    var target by remember { mutableStateOf("en") }
    var entriesText by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Nuevo glosario") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.verticalScroll(rememberScrollState())) {
                OutlinedTextField(name, { name = it }, label = { Text("Nombre") }, singleLine = true)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(source, { source = it }, label = { Text("Origen") }, singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(target, { target = it }, label = { Text("Destino") }, singleLine = true, modifier = Modifier.weight(1f))
                }
                OutlinedTextField(
                    entriesText,
                    { entriesText = it },
                    label = { Text("Términos (uno por línea: original=traducción)") },
                    minLines = 4,
                )
            }
        },
        confirmButton = {
            Button(
                enabled = name.isNotBlank(),
                onClick = { onCreate(name.trim(), source.trim(), target.trim(), entriesText.lines()) },
            ) { Text("Crear") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}
