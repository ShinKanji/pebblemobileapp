package coredevices.util.transcription

import DocumentAttachment
import PlatformContext
import co.touchlab.kermit.Logger
import com.geniex.sdk.GenieXSdk
import com.geniex.sdk.ModelManagerWrapper
import com.geniex.sdk.bean.ChatMessage
import com.geniex.sdk.bean.GenerationConfig
import com.geniex.sdk.bean.HubSource
import com.geniex.sdk.bean.LlmStreamResult
import com.geniex.sdk.bean.ModelConfig
import com.geniex.sdk.bean.ModelPullInput
import com.geniex.sdk.bean.ModelType
import com.geniex.sdk.bean.SamplerConfig
import com.geniex.sdk.bean.LlmCreateInput
import com.geniex.sdk.LlmWrapper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.io.buffered
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import java.io.File
import java.util.UUID
import java.util.zip.ZipInputStream

/**
 * Local LLM for the Index agent, backed by Qualcomm's GenieX runtime (NPU).
 *
 * Model files come from the user through the system file picker and are registered with
 * GenieX's model manager as local files; nothing is downloaded.
 */
class GenieXLocalLmEngine(
    private val platformContext: PlatformContext,
) : LocalLmEngine {
    companion object {
        private val logger = Logger.withTag("GenieXLocalLmEngine")
        private const val ENGINE_ID = "geniex-lm"
        private const val COMPUTE_UNIT = "npu"
        private const val MODELS_DIR = "models"
    }

    override val id: String = ENGINE_ID
    override val displayName: String = "GenieX"

    private val context get() = platformContext.context
    private val modelRoot: File get() = File(context.filesDir, MODELS_DIR).also { it.mkdirs() }
    private val mutex = Mutex()
    private var loadedModelId: String? = null
    private var wrapper: LlmWrapper? = null

    override fun isSupported(): Boolean = true

    private suspend fun ensureInit(): Boolean = withContext(Dispatchers.IO) {
        try {
            GenieXSdk.getInstance().init(context)
            true
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            logger.e(t) { "GenieX initialization failed" }
            false
        }
    }

    override suspend fun isAvailable(): Boolean = ensureInit()

    override suspend fun models(): List<LocalModel> = withContext(Dispatchers.IO) {
        if (!ensureInit()) return@withContext emptyList()
        ModelManagerWrapper.list().mapNotNull { name ->
            if (ModelManagerWrapper.getType(name) != ModelType.LLM) return@mapNotNull null
            val dir = File(modelRoot, name)
            LocalModel(
                id = name,
                displayName = name,
                sizeBytes = dir.takeIf { it.exists() }
                    ?.walkTopDown()?.filter { it.isFile }?.sumOf { it.length() } ?: 0L,
            )
        }
    }

    override suspend fun importModel(
        modelName: String,
        files: List<DocumentAttachment>,
    ): LocalModel = withContext(Dispatchers.IO) {
        if (!ensureInit()) throw TranscriptionException.TranscriptionServiceUnavailable()
        if (files.isEmpty()) throw TranscriptionException.TranscriptionServiceError("No model files selected")

        val name = sanitize(modelName)
        val target = File(modelRoot, name)
        if (target.exists()) target.deleteRecursively()
        target.mkdirs()
        try {
            val singleZip = files.singleOrNull()
                ?.takeIf { it.fileName.endsWith(".zip", ignoreCase = true) }
            if (singleZip != null) {
                extractZip(singleZip, target)
            } else {
                files.forEach { attachment ->
                    val destination = File(target, sanitize(attachment.fileName))
                    SystemFileSystem.sink(Path(destination.absolutePath)).buffered().use { sink ->
                        attachment.source().use { source -> source.transferTo(sink) }
                    }
                }
            }

            var error: String? = null
            val terminal = ModelManagerWrapper.pullFlow(
                ModelPullInput(
                    model_name = name,
                    hub = HubSource.LOCALFS,
                    local_path = target.absolutePath,
                    model_type = ModelType.LLM,
                )
            ).first { event ->
                when (event) {
                    is ModelManagerWrapper.PullEvent.Progress -> false
                    ModelManagerWrapper.PullEvent.Completed -> true
                    is ModelManagerWrapper.PullEvent.Error -> {
                        error = event.message
                        true
                    }
                }
            }
            error?.let { throw TranscriptionException.TranscriptionServiceError("Model import failed: $it") }
            check(terminal is ModelManagerWrapper.PullEvent.Completed)
            LocalModel(
                id = name,
                displayName = name,
                sizeBytes = target.walkTopDown().filter { it.isFile }.sumOf { it.length() },
            )
        } catch (e: TranscriptionException) {
            target.deleteRecursively()
            throw e
        } catch (e: Exception) {
            target.deleteRecursively()
            throw TranscriptionException.TranscriptionServiceError(
                "Model import failed: ${e.message}",
                cause = e,
            )
        }
    }

    override suspend fun deleteModel(modelId: String) = withContext(Dispatchers.IO) {
        ensureInit()
        mutex.withLock {
            if (loadedModelId == modelId) {
                wrapper?.destroy()
                wrapper = null
                loadedModelId = null
            }
        }
        File(modelRoot, modelId).deleteRecursively()
        runCatching { ModelManagerWrapper.remove(modelId) }
        Unit
    }

    override suspend fun complete(
        modelId: String?,
        messages: List<LmMessage>,
        toolsJson: String?,
        maxTokens: Int,
    ): LmCompletion = withContext(Dispatchers.IO) {
        if (!ensureInit()) throw TranscriptionException.TranscriptionServiceUnavailable()

        val resolvedId = modelId ?: firstLlmModel()
            ?: throw TranscriptionException.TranscriptionRequiresDownload("No local agent model imported")

        mutex.withLock {
            val llm = loadModel(resolvedId)
            val chat = messages.map { ChatMessage(role = it.role, content = it.content) }.toTypedArray()
            val template = llm.applyChatTemplate(chat, toolsJson, false).getOrThrow()
            val config = GenerationConfig(
                maxTokens = maxTokens,
                samplerConfig = template.chatTemplateGrammar?.let { SamplerConfig(chatTemplateGrammar = it) },
            )

            val output = StringBuilder()
            llm.generateStreamFlow(prompt = template.formattedText, config = config).collect { result ->
                when (result) {
                    is LlmStreamResult.Token -> output.append(result.text)
                    is LlmStreamResult.Completed -> Unit
                    is LlmStreamResult.Error -> throw result.throwable
                }
            }
            LmCompletion(output.toString(), resolvedId)
        }
    }

    private suspend fun firstLlmModel(): String? =
        ModelManagerWrapper.list().firstOrNull { ModelManagerWrapper.getType(it) == ModelType.LLM }

    private suspend fun loadModel(modelId: String): LlmWrapper {
        wrapper?.takeIf { loadedModelId == modelId }?.let { return it }
        val paths = ModelManagerWrapper.getPaths(modelId)
            ?: throw TranscriptionException.TranscriptionRequiresDownload("Model $modelId is not imported")

        wrapper?.destroy()
        wrapper = null
        loadedModelId = null

        val isQairt = paths.runtime_id == "qairt"
        val created = LlmWrapper.builder()
            .llmCreateInput(
                LlmCreateInput(
                    model_path = paths.model_path,
                    tokenizer_path = paths.tokenizer_path,
                    config = if (isQairt) {
                        // QAIRT bundles fix the KV cache and context at compile time.
                        ModelConfig(nCtx = 0, nGpuLayers = 0)
                    } else {
                        ModelConfig(nCtx = 4096)
                    },
                    runtime_id = paths.runtime_id,
                    compute_unit = COMPUTE_UNIT,
                )
            )
            .build()
            .getOrThrow()
        wrapper = created
        loadedModelId = modelId
        return created
    }

    private fun sanitize(name: String): String {
        val base = name.substringAfterLast('/').substringAfterLast('\\').ifBlank { "model" }
        return base.replace(Regex("[^A-Za-z0-9._-]"), "_")
    }

    /** Extracts a picked zip into [target], keeping its internal layout and rejecting zip-slip. */
    private fun extractZip(zip: DocumentAttachment, target: File) {
        val tempZip = File(context.cacheDir, "lm_${UUID.randomUUID()}.zip")
        try {
            SystemFileSystem.sink(Path(tempZip.absolutePath)).buffered().use { sink ->
                zip.source().use { source -> source.transferTo(sink) }
            }
            ZipInputStream(tempZip.inputStream().buffered()).use { zis ->
                var entry = zis.nextEntry
                while (entry != null) {
                    val out = File(target, entry.name)
                    if (!out.canonicalPath.startsWith(target.canonicalPath + File.separator)) {
                        throw SecurityException("Zip entry outside target dir: ${entry.name}")
                    }
                    if (entry.isDirectory) {
                        out.mkdirs()
                    } else {
                        out.parentFile?.mkdirs()
                        out.outputStream().use { output -> zis.copyTo(output) }
                    }
                    zis.closeEntry()
                    entry = zis.nextEntry
                }
            }
        } finally {
            tempZip.delete()
        }
    }
}
