package com.stealthtranslate.core.model

/** Category of downloadable/installable model. */
enum class ModelKind { NMT, LLM, OCR, ASR, TTS }

/** Engine compatibility of a model. */
enum class EngineCompat { BERGAMOT, LLAMA_CPP, TESSERACT, VOSK, SYSTEM_TTS, ANY }

/**
 * One downloadable file that belongs to a model package.
 *
 * @param sha256 Hex-encoded SHA-256 of the file. When known it is mandatory for install.
 */
data class ModelArtifact(
    val fileName: String,
    val url: String,
    val bytes: Long,
    val sha256: String? = null,
)

/** Full description of a model as presented by the model manager (spec §14). */
data class ModelDescriptor(
    val id: String,
    val kind: ModelKind,
    val displayName: String,
    val provenance: String,
    val repositoryUrl: String,
    val license: String,
    val version: String,
    /** ISO language codes or "xx-yy" pairs this model supports. */
    val languages: List<String>,
    val artifacts: List<ModelArtifact>,
    val engine: EngineCompat,
    val recommendedRamBytes: Long,
    val speedHint: String? = null,
    val qualityHint: String? = null,
    val notes: String? = null,
) {
    val downloadBytes: Long get() = artifacts.sumOf { it.bytes }
}

/** Installation state of a model on this device. */
enum class InstallState { NOT_INSTALLED, INSTALLING, INSTALLED, UPDATE_AVAILABLE, CORRUPT }

data class ModelStatus(
    val descriptor: ModelDescriptor,
    val state: InstallState,
    val installedBytes: Long = 0,
    val installedVersion: String? = null,
    val progress: Float? = null,
)

/** Snapshot of the device used to size model downloads and pick thread counts. */
data class DeviceProfile(
    val totalRamBytes: Long,
    val availableRamBytes: Long,
    val abis: List<String>,
    val coreCount: Int,
) {
    fun recommendedLlmThreads(): Int = (coreCount / 2).coerceIn(2, 6)
    fun canFit(bytes: Long): Boolean = availableRamBytes > bytes * 2
}
