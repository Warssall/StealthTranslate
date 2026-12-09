package com.stealthtranslate.app.screens

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.FileProvider
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material3.Button
import androidx.compose.material3.Card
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import com.stealthtranslate.app.AppContainer
import com.stealthtranslate.core.model.Languages
import com.stealthtranslate.core.ui.HintText
import com.stealthtranslate.ocr.Tessdata
import com.stealthtranslate.ocr.TesseractEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Camera OCR (spec §8): import `.traineddata` packs, photograph (or pick)
 * an image, run Tesseract on-device and hand the extracted text to the
 * translator. Nothing is uploaded; no language pack is downloaded.
 */
@Composable
fun OcrScreen(
    container: AppContainer,
    onUseText: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current

    var installed by remember {
        mutableStateOf(Tessdata.installedLanguages(container.root))
    }
    var selectedCode by remember {
        mutableStateOf(
            container.settings.getString("tess_lang", "")?.takeIf { installed.contains(it) }
                ?: installed.firstOrNull() ?: "",
        )
    }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    var extracted by remember { mutableStateOf<String?>(null) }
    var confidence by remember { mutableStateOf(-1) }
    var langMenu by remember { mutableStateOf(false) }

    fun runOcr(bitmap: Bitmap) {
        busy = true
        status = "Reconociendo texto…"
        extracted = null
        scope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    val engine = TesseractEngine.create(container.root, selectedCode)
                        ?: return@withContext TesseractEngine.Result.NotInstalled
                    try {
                        engine.recognize(bitmap)
                    } finally {
                        engine.close()
                    }
                }
                when (result) {
                    is TesseractEngine.Result.Text -> {
                        extracted = result.text
                        confidence = result.meanConfidence
                        status = if (result.text.isBlank()) {
                            "Sin texto reconocible (prueba con más luz/nitidez)."
                        } else {
                            "Confianza media: ${result.meanConfidence}%"
                        }
                    }
                    TesseractEngine.Result.NotInstalled ->
                        status = "Falta el paquete de idioma: importa un .traineddata."
                    is TesseractEngine.Result.Failed ->
                        status = "Fallo de OCR: ${result.detail}"
                }
            } catch (e: Exception) {
                status = "Error: ${e.message}"
            } finally {
                busy = false
                bitmap.recycle()
            }
        }
    }

    // Import .traineddata (one or several files).
    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris: List<Uri> ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        scope.launch {
            busy = true
            status = null
            try {
                val imported = withContext(Dispatchers.IO) {
                    uris.mapNotNull { uri ->
                        val name = uri.lastPathSegment?.substringAfterLast('/')
                            ?: return@mapNotNull null
                        val bytes = context.contentResolver.openInputStream(uri)
                            ?.use { it.readBytes() } ?: return@mapNotNull null
                        Tessdata.importTrainedData(container.root, name, bytes)
                    }
                }
                installed = Tessdata.installedLanguages(container.root)
                if (imported.isEmpty()) {
                    status = "Ningún .traineddata válido en los archivos elegidos."
                } else {
                    selectedCode = imported.last()
                    container.settings.putString("tess_lang", selectedCode)
                    status = "Importados: ${imported.joinToString()}"
                }
            } catch (e: Exception) {
                status = "Error al importar: ${e.message}"
            } finally {
                busy = false
            }
        }
    }

    // Full-resolution photo via the system camera (FileProvider target).
    var photoUri by remember { mutableStateOf<Uri?>(null) }
    val cameraLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.TakePicture(),
    ) { ok ->
        val uri = photoUri
        if (!ok || uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            try {
                val bitmap = withContext(Dispatchers.IO) { decodeSampled(context, uri, maxDim = 2400) }
                if (bitmap == null) {
                    status = "No se pudo leer la foto."
                } else {
                    runOcr(bitmap)
                }
            } catch (e: Exception) {
                status = "Error al leer la foto: ${e.message}"
            }
        }
    }

    // Pick an existing image.
    val pickLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            try {
                val bitmap = withContext(Dispatchers.IO) { decodeSampled(context, uri, maxDim = 2400) }
                if (bitmap == null) {
                    status = "No se pudo leer la imagen."
                } else {
                    runOcr(bitmap)
                }
            } catch (e: Exception) {
                status = "Error: ${e.message}"
            }
        }
    }

    Column(
        modifier = modifier.fillMaxSize().padding(16.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("OCR de cámara", style = MaterialTheme.typography.headlineSmall)
        HintText(
            "Reconoce texto en fotos al instante, en el dispositivo. " +
                "Importa antes el paquete .traineddata del idioma (p. ej. " +
                "spa.traineddata del repositorio tessdata_fast).",
        )

        // Language selector (only installed packs).
        Box {
            OutlinedTextField(
                value = displayNameForTess(selectedCode),
                onValueChange = {},
                readOnly = true,
                label = { Text("Idioma del OCR") },
                trailingIcon = {
                    IconButton(onClick = { langMenu = true }) {
                        Icon(Icons.Filled.ArrowDropDown, contentDescription = "Abrir lista")
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            )
            DropdownMenu(expanded = langMenu, onDismissRequest = { langMenu = false }) {
                if (installed.isEmpty()) {
                    DropdownMenuItem(
                        text = { Text("Ninguno importado") },
                        onClick = { langMenu = false },
                    )
                }
                installed.forEach { code ->
                    DropdownMenuItem(
                        text = { Text(displayNameForTess(code)) },
                        onClick = {
                            selectedCode = code
                            container.settings.putString("tess_lang", code)
                            langMenu = false
                        },
                    )
                }
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                onClick = { importLauncher.launch(arrayOf("application/octet-stream", "*/*")) },
                modifier = Modifier.weight(1f),
            ) { Text("Importar .traineddata…") }
            OutlinedButton(
                onClick = { pickLauncher.launch(arrayOf("image/*")) },
                enabled = !busy && selectedCode.isNotBlank(),
                modifier = Modifier.weight(1f),
            ) { Text("Elegir imagen") }
        }

        Button(
            onClick = {
                if (selectedCode.isBlank()) {
                    status = "Importa primero un paquete de idioma."
                    return@Button
                }
                val dir = File(context.cacheDir, "ocr").apply { mkdirs() }
                val file = File(dir, "photo-${System.currentTimeMillis()}.jpg")
                val uri = FileProvider.getUriForFile(
                    context,
                    "${context.packageName}.fileprovider",
                    file,
                )
                photoUri = uri
                cameraLauncher.launch(uri)
            },
            enabled = !busy && selectedCode.isNotBlank(),
            modifier = Modifier.fillMaxWidth(),
        ) { Text("Hacer foto") }

        if (installed.isEmpty()) {
            Card(modifier = Modifier.fillMaxWidth()) {
                Text(
                    "Sin idiomas de OCR: importa un archivo .traineddata " +
                        "(por ejemplo desde github.com/tesseract-ocr/tessdata_fast).",
                    modifier = Modifier.padding(12.dp),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }

        if (busy) {
            Text(status ?: "Procesando…", style = MaterialTheme.typography.bodyMedium)
        }

        extracted?.let { text ->
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(text.ifBlank { "(sin texto)" }, style = MaterialTheme.typography.bodyMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = {
                                clipboard.setText(AnnotatedString(text))
                                status = "Texto copiado."
                            },
                            modifier = Modifier.weight(1f),
                        ) { Text("Copiar") }
                        Button(
                            onClick = { onUseText(text) },
                            enabled = text.isNotBlank(),
                            modifier = Modifier.weight(1f),
                        ) { Text("Usar en Traducir") }
                    }
                }
            }
        }

        status?.let {
            if (!busy) Text(it, style = MaterialTheme.typography.bodySmall)
        }
    }
}

private fun displayNameForTess(code: String): String {
    if (code.isBlank()) return "—"
    val iso = Tessdata.ISO_BY_TESS[code] ?: code
    val lang = Languages.find(iso)
    return lang?.let { "${it.nativeName} ($code)" } ?: code
}

/** Decodes [uri] scaled so the longest edge is <= [maxDim] (bounded memory). */
private fun decodeSampled(context: android.content.Context, uri: Uri, maxDim: Int): Bitmap? {
    return try {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, bounds)
        }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= maxDim ||
            bounds.outHeight / (sample * 2) >= maxDim
        ) {
            sample *= 2
        }
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, opts)
        }
    } catch (_: Exception) {
        null
    }
}
