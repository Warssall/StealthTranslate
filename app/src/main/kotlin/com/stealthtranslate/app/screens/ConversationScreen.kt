package com.stealthtranslate.app.screens

import android.Manifest
import android.content.Context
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import com.stealthtranslate.core.model.Language
import com.stealthtranslate.core.model.Languages
import com.stealthtranslate.core.model.TranslationRequest
import com.stealthtranslate.core.ui.HintText
import com.stealthtranslate.speech.MicCapture
import com.stealthtranslate.speech.SystemTts
import com.stealthtranslate.speech.TurnDetector
import com.stealthtranslate.speech.VoskAsr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import java.util.zip.ZipInputStream

private const val KEY_ASR_PATH = "asr_model_path"

private data class Turn(val you: String, val translation: String)

/**
 * Conversation mode (spec §9): continuous dictation with turn-taking — the
 * user speaks, Vosk transcribes on-device, the local-first service translates
 * and the system TTS speaks the answer aloud. Requires an imported Vosk
 * model (nothing is downloaded) and RECORD_AUDIO.
 */
@Composable
fun ConversationScreen(container: AppContainer, modifier: Modifier = Modifier) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    var sourceLang by remember { mutableStateOf<Language?>(null) }
    var targetLang by remember { mutableStateOf(Languages.ENGLISH) }
    var modelPath by remember {
        mutableStateOf(container.settings.getString(KEY_ASR_PATH, "") ?: "")
    }
    var status by remember { mutableStateOf<String?>(null) }
    var partial by remember { mutableStateOf("") }
    var turns by remember { mutableStateOf(emptyList<Turn>()) }
    var listening by remember { mutableStateOf(false) }
    var micLevel by remember { mutableStateOf(0f) }

    // Model import (SAF zip, e.g. vosk-model-small-es-0.15.zip).
    val modelLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            try {
                val asrRoot = File(context.filesDir, "asr")
                var rootName = "model"
                withContext(Dispatchers.IO) {
                    asrRoot.deleteRecursively()
                    asrRoot.mkdirs()
                    val zis = ZipInputStream(
                        context.contentResolver.openInputStream(uri)
                            ?: throw java.io.IOException("No se pudo leer el zip"),
                    )
                    var first = true
                    while (true) {
                        val entry = zis.nextEntry ?: break
                        if (entry.isDirectory) {
                            if (first) {
                                rootName = entry.name.trim('/')
                                first = false
                            }
                            zis.closeEntry()
                            continue
                        }
                        if (first) {
                            rootName = entry.name.substringBefore('/')
                            first = false
                        }
                        val out = File(asrRoot, entry.name)
                        // Zip-slip guard.
                        if (!out.canonicalPath.startsWith(asrRoot.canonicalPath + File.separator)) {
                            throw java.io.IOException("Entrada insegura en el zip: ${entry.name}")
                        }
                        out.parentFile?.mkdirs()
                        out.outputStream().use { zis.copyTo(it) }
                        zis.closeEntry()
                    }
                    zis.close()
                }
                val dir = File(asrRoot, rootName)
                val ok = VoskAsr.open(dir) != null
                if (!ok) throw IllegalStateException("El zip no contiene un modelo Vosk válido")
                container.settings.putString(KEY_ASR_PATH, dir.absolutePath)
                modelPath = dir.absolutePath
                status = "Modelo ASR listo: ${dir.name}"
            } catch (e: Exception) {
                status = "Error al importar modelo: ${e.message}"
            }
        }
    }

    // Live ASR session.
    var asr by remember { mutableStateOf<VoskAsr?>(null) }
    var mic by remember { mutableStateOf<MicCapture?>(null) }
    var tts by remember { mutableStateOf<SystemTts?>(null) }
    val turnDetector = remember { TurnDetector() }
    // Capture thread and main thread share these; the detector itself is
    // touched ONLY on the main thread (posted from the mic callback).
    val lastFrameAt = remember { java.util.concurrent.atomic.AtomicLong(0L) }
    val liveText = remember { java.util.concurrent.atomic.AtomicReference("") }
    val mainHandler = remember { android.os.Handler(android.os.Looper.getMainLooper()) }
    var utteranceId by remember { mutableStateOf(0) }

    fun stopSession() {
        mic?.cancel()
        mic = null
        asr?.close()
        asr = null
        listening = false
        partial = ""
        liveText.set("")
        turnDetector.reset()
    }

    DisposableEffect(Unit) {
        onDispose {
            mic?.cancel()
            asr?.close()
            tts?.stop()
        }
    }

    fun processUtterance(text: String) {
        if (text.isBlank()) return
        turns = turns + Turn(text, "…")
        scope.launch {
            try {
                val result = container.service.translate(
                    TranslationRequest(
                        text = text,
                        source = sourceLang,
                        target = targetLang,
                        engine = EngineChoice.AUTO,
                    ),
                )
                turns = turns.dropLast(1) + Turn(text, result.text)
                val locale = Locale.forLanguageTag(targetLang.code)
                utteranceId += 1
                tts?.speak(result.text, locale, "utt-$utteranceId")
            } catch (e: Exception) {
                turns = turns.dropLast(1) + Turn(text, "⚠ ${e.message}")
            }
        }
    }

    fun startListening() {
        if (modelPath.isBlank()) {
            status = "Importa primero un modelo Vosk (zip)."
            return
        }
        scope.launch {
            try {
                val opened = withContext(Dispatchers.IO) {
                    VoskAsr.open(File(modelPath))
                }
                if (opened == null) {
                    status = "No se pudo abrir el modelo ASR."
                    return@launch
                }
                asr = opened
                if (tts == null) {
                    tts = SystemTts(context, object : SystemTts.Listener {
                        override fun onReady() {}
                        override fun onEngineMissing() {
                            status = "Sin motor TTS en el dispositivo."
                        }
                        override fun onUtteranceDone(utteranceId: String) {}
                        override fun onUtteranceError(utteranceId: String) {}
                    })
                }
                turnDetector.reset()
                liveText.set("")
                partial = ""
                listening = true
                mic = MicCapture(object : MicCapture.Listener {
                    override fun onFrame(pcm: ByteArray, length: Int) {
                        lastFrameAt.set(System.currentTimeMillis())
                        val engine = asr ?: return
                        val finalReady = engine.feed(pcm, 0, length)
                        val text = if (finalReady) {
                            VoskAsr.textOf(engine.finalResult())
                        } else {
                            VoskAsr.textOf(engine.partialResult())
                        }
                        liveText.set(text)
                        val now = System.currentTimeMillis()
                        mainHandler.post {
                            if (finalReady) {
                                turnDetector.onFinal(text, now)
                                turnDetector.drainEvents().forEach { event ->
                                    if (event == TurnDetector.Event.END_OF_UTTERANCE) {
                                        val done = turnDetector.lastFinal().ifBlank { text }
                                        liveText.set("")
                                        turnDetector.reset()
                                        processUtterance(done)
                                    }
                                }
                            } else {
                                turnDetector.onPartial(now)
                            }
                        }
                    }

                    override fun onRms(rms: Double) {
                        val now = System.currentTimeMillis()
                        mainHandler.post {
                            micLevel = rms.toFloat().coerceIn(0f, 1f)
                            turnDetector.onSpeechLevel(now, rms)
                        }
                    }

                    override fun onError(detail: String) {
                        mainHandler.post { status = "Mic: $detail" }
                    }
                })
                mic?.start()
                status = "Escuchando…"
            } catch (e: Exception) {
                status = "Error: ${e.message}"
                stopSession()
            }
        }
    }

    // Silence ticker (feeds the endpoint detector while listening).
    val ticker = remember(listening) { listening }
    androidx.compose.runtime.LaunchedEffect(ticker) {
        while (isActive && ticker) {
            delay(200)
            val now = System.currentTimeMillis()
            val last = lastFrameAt.get()
            val silence = if (last == 0L) 0 else (now - last).toInt()
            turnDetector.onSilenceTick(now, silence)
            partial = liveText.get()
            turnDetector.drainEvents().forEach { event ->
                if (event == TurnDetector.Event.END_OF_UTTERANCE) {
                    val done = turnDetector.lastFinal().ifBlank { liveText.get() }
                    liveText.set("")
                    turnDetector.reset()
                    processUtterance(done)
                }
            }
        }
    }

    // RECORD_AUDIO gate.
    val micPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) startListening() else status = "Permiso de micrófono denegado."
    }

    Column(
        modifier = modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Conversación", style = MaterialTheme.typography.headlineSmall)
        HintText(
            "Habla y la respuesta se traduce y se lee en voz alta, todo en el " +
                "dispositivo. Requiere un modelo Vosk importado y micrófono.",
        )

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            LangSelect(
                label = "Tú hablas",
                selected = sourceLang,
                includeAuto = true,
                onSelect = { sourceLang = it },
                modifier = Modifier.weight(1f),
            )
            LangSelect(
                label = "Responder en",
                selected = targetLang,
                includeAuto = false,
                onSelect = { targetLang = it ?: Languages.ENGLISH },
                modifier = Modifier.weight(1f),
            )
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            OutlinedButton(
                onClick = { modelLauncher.launch(arrayOf("application/zip", "*/*")) },
                modifier = Modifier.weight(1f),
            ) { Text("Importar modelo ASR…") }
            if (listening) {
                Button(
                    onClick = {
                        stopSession()
                        status = "Detenido."
                    },
                    modifier = Modifier.weight(1f),
                ) { Text("Detener") }
            } else {
                Button(
                    onClick = {
                        if (modelPath.isBlank()) {
                            status = "Importa primero un modelo Vosk (zip)."
                        } else {
                            micPermission.launch(Manifest.permission.RECORD_AUDIO)
                        }
                    },
                    enabled = modelPath.isNotBlank(),
                    modifier = Modifier.weight(1f),
                ) { Text("Hablar") }
            }
        }

        if (listening) {
            LinearLevel(micLevel)
            Card(modifier = Modifier.fillMaxWidth()) {
                Text(
                    partial.ifBlank { "…" },
                    modifier = Modifier.padding(12.dp),
                    style = MaterialTheme.typography.bodyLarge,
                )
            }
        }

        if (turns.isEmpty()) {
            HintText("Todavía no hay turnos.")
        } else {
            LazyColumn(modifier = Modifier.weight(1f)) {
                items(turns) { turn ->
                    Card(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(turn.you, style = MaterialTheme.typography.bodyMedium)
                            Text(
                                turn.translation,
                                color = MaterialTheme.colorScheme.primary,
                                style = MaterialTheme.typography.bodyLarge,
                            )
                        }
                    }
                }
            }
        }

        status?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
    }
}

@Composable
private fun LinearLevel(level: Float) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        androidx.compose.material3.LinearProgressIndicator(
            progress = { level.coerceIn(0f, 1f) },
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun LangSelect(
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
