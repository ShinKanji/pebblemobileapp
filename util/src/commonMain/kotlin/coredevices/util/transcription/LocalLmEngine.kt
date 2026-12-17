package coredevices.util.transcription

import DocumentAttachment

/** One chat message for a local language model. */
data class LmMessage(val role: String, val content: String)

/** Result of one local language-model turn. */
data class LmCompletion(val text: String, val modelUsed: String? = null)

/**
 * An on-device LLM used by the local Index agent for tool calling.
 *
 * Android implements this with GenieX; platforms without a local runtime register
 * [UnavailableLocalLmEngine]. Models are imported by the user, never downloaded implicitly.
 */
interface LocalLmEngine {
    val id: String
    val displayName: String

    /** Synchronous hardware check for callers that cannot suspend (agent construction). */
    fun isSupported(): Boolean

    suspend fun isAvailable(): Boolean
    suspend fun models(): List<LocalModel>
    suspend fun importModel(modelName: String, files: List<DocumentAttachment>): LocalModel
    suspend fun deleteModel(modelId: String)

    /**
     * Run one chat turn.
     *
     * @param modelId Imported model to run, or null for the configured/first available one.
     * @param toolsJson OpenAI-style tool array, or null for plain chat.
     * @return The assistant text, which may contain the model's tool-call markup.
     */
    suspend fun complete(
        modelId: String?,
        messages: List<LmMessage>,
        toolsJson: String?,
        maxTokens: Int,
    ): LmCompletion
}

/** Engine used on platforms where local LLM inference is not implemented (e.g. iOS). */
class UnavailableLocalLmEngine : LocalLmEngine {
    override val id = "unavailable"
    override val displayName = "Unavailable"

    override fun isSupported(): Boolean = false

    override suspend fun isAvailable(): Boolean = false

    override suspend fun models(): List<LocalModel> = emptyList()

    override suspend fun importModel(modelName: String, files: List<DocumentAttachment>): LocalModel =
        throw TranscriptionException.TranscriptionServiceUnavailable()

    override suspend fun deleteModel(modelId: String) = Unit

    override suspend fun complete(
        modelId: String?,
        messages: List<LmMessage>,
        toolsJson: String?,
        maxTokens: Int,
    ): LmCompletion = throw TranscriptionException.TranscriptionServiceUnavailable()
}

/** Resolves the engine selected by [coredevices.util.LmConfig.engineId]. */
class LocalLmEngines(engines: List<LocalLmEngine>) {
    val all: List<LocalLmEngine> = engines

    fun resolve(engineId: String?): LocalLmEngine? =
        engineId?.let { id -> all.firstOrNull { it.id == id } } ?: all.firstOrNull()
}
