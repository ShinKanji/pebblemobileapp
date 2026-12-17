package coredevices.util.transcription

import DocumentAttachment
import kotlinx.coroutines.channels.Channel
import kotlin.time.Duration

/** A model already imported into the app's local model store. */
data class LocalModel(
    val id: String,
    val displayName: String,
    val sizeBytes: Long = 0L,
)

/**
 * An on-device speech-to-text engine.
 *
 * Engines own their runtime and model lifecycle. Android implements this with GenieX; platforms
 * without a local runtime register [UnavailableLocalAsrEngine] instead. Model files are imported
 * by the user and live in the app's model store, so nothing is downloaded behind their back.
 */
interface LocalAsrEngine {
    /** Stable id persisted in [coredevices.util.STTConfig.localEngineId]. */
    val id: String
    val displayName: String
    val onInitialized: Channel<Boolean>

    /** Whether a model is currently loaded and ready to run. */
    val isModelReady: Boolean

    /** Whether models are user-imported (true) rather than downloaded from the model hub (false). */
    val supportsModelImport: Boolean get() = false

    /** Kick off runtime initialization in the background, if the engine needs one. */
    fun earlyInit() {}

    /** Whether this device can run the engine at all. */
    suspend fun isAvailable(): Boolean

    /** Models currently imported into the app's model store. */
    suspend fun models(): List<LocalModel>

    /**
     * Copy [files] into the model store under [modelName] and register them with the engine.
     * Throws [TranscriptionException.TranscriptionServiceError] if the runtime rejects them.
     */
    suspend fun importModel(modelName: String, files: List<DocumentAttachment>): LocalModel

    suspend fun deleteModel(modelId: String)

    /**
     * Transcribe mono PCM16 [audio] captured at [sampleRate].
     *
     * @param language ISO 639-1 hint, or null to let the model detect it.
     * @param timeout Overall budget for loading + inference, or null for the engine default.
     */
    suspend fun transcribe(
        modelId: String,
        audio: ByteArray,
        sampleRate: Int,
        language: String?,
        timeout: Duration?,
    ): String
}

/** Engine used on platforms where local inference is not implemented (e.g. iOS). */
class UnavailableLocalAsrEngine : LocalAsrEngine {
    override val id = "unavailable"
    override val displayName = "Unavailable"
    override val onInitialized: Channel<Boolean> = Channel<Boolean>(Channel.CONFLATED).apply { trySend(false) }
    override val isModelReady = false

    override suspend fun isAvailable(): Boolean = false

    override suspend fun models(): List<LocalModel> = emptyList()

    override suspend fun importModel(modelName: String, files: List<DocumentAttachment>): LocalModel =
        throw TranscriptionException.TranscriptionServiceUnavailable()

    override suspend fun deleteModel(modelId: String) = Unit

    override suspend fun transcribe(
        modelId: String,
        audio: ByteArray,
        sampleRate: Int,
        language: String?,
        timeout: Duration?,
    ): String = throw TranscriptionException.TranscriptionServiceUnavailable()
}

/** Resolves the engine selected by [coredevices.util.STTConfig.localEngineId]. */
class LocalAsrEngines(engines: List<LocalAsrEngine>) {
    val all: List<LocalAsrEngine> = engines

    fun resolve(engineId: String?): LocalAsrEngine? =
        engineId?.let { id -> all.firstOrNull { it.id == id } } ?: all.firstOrNull()
}
