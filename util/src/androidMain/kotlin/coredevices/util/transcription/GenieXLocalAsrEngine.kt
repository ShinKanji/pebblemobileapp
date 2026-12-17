package coredevices.util.transcription

import DocumentAttachment
import PlatformContext
import co.touchlab.kermit.Logger
import com.geniex.sdk.GenieXSdk
import com.geniex.sdk.ModelManagerWrapper
import com.geniex.sdk.VlmWrapper
import com.geniex.sdk.bean.GenerationConfig
import com.geniex.sdk.bean.HubSource
import com.geniex.sdk.bean.LlmStreamResult
import com.geniex.sdk.bean.ModelConfig
import com.geniex.sdk.bean.ModelPaths
import com.geniex.sdk.bean.ModelPullInput
import com.geniex.sdk.bean.ModelType
import com.geniex.sdk.bean.RuntimeIdValue
import com.geniex.sdk.bean.VlmChatMessage
import com.geniex.sdk.bean.VlmContent
import com.geniex.sdk.bean.VlmCreateInput
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.io.buffered
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import java.io.File
import java.util.UUID
import java.util.zip.ZipInputStream
import kotlin.time.Duration

/**
 * Local ASR through Qualcomm's GenieX runtime.
 *
 * The user imports a model bundle (directory contents) with the system file picker; it is stored
 * in the app's model directory and registered with GenieX's model manager as a local model, so no
 * network download happens. Inference runs on the Hexagon NPU through a VLM wrapper, feeding the
 * clip as an audio attachment.
 */
class GenieXLocalAsrEngine(
    private val platformContext: PlatformContext,
) : LocalAsrEngine {
    companion object {
        private val logger = Logger.withTag("GenieXLocalAsrEngine")
        private const val TARGET_SAMPLE_RATE = 16_000
        private const val ENGINE_ID = "geniex"
        private const val COMPUTE_UNIT = "npu"
        private const val MAX_TOKENS = 512
        private const val MODELS_DIR = "models"
    }

    override val id: String = ENGINE_ID
    override val displayName: String = "GenieX"
    override val onInitialized: Channel<Boolean> = Channel<Boolean>(Channel.CONFLATED)
    override val isModelReady: Boolean get() = wrapper != null
    override val supportsModelImport: Boolean = true

    private val context get() = platformContext.context
    private val modelRoot: File get() = File(context.filesDir, MODELS_DIR).also { it.mkdirs() }
    private val mutex = Mutex()
    private var loadedModelId: String? = null
    private var wrapper: VlmWrapper? = null

    private suspend fun ensureInit(): Boolean = withContext(Dispatchers.IO) {
        try {
            GenieXSdk.getInstance().init(context)
            onInitialized.trySend(true)
            true
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            logger.e(t) { "GenieX initialization failed" }
            false
        }
    }

    override fun earlyInit() {
        // The runtime has no model-independent warm-up; initialization happens on first use.
        onInitialized.trySend(true)
    }

    override suspend fun isAvailable(): Boolean = ensureInit()

    override suspend fun models(): List<LocalModel> = withContext(Dispatchers.IO) {
        if (!ensureInit()) return@withContext emptyList()
        ModelManagerWrapper.list().mapNotNull { name ->
            if (ModelManagerWrapper.getType(name) != ModelType.VLM) return@mapNotNull null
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
                    val fileName = sanitize(attachment.fileName)
                    val destination = File(target, fileName)
                    SystemFileSystem.sink(Path(destination.absolutePath)).buffered().use { sink ->
                        attachment.source().use { source -> source.transferTo(sink) }
                    }
                }
            }

            var error: String? = null
            ModelManagerWrapper.pullFlow(
                ModelPullInput(
                    model_name = name,
                    hub = HubSource.LOCALFS,
                    local_path = target.absolutePath,
                    model_type = ModelType.VLM,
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

            LocalModel(
                id = name,
                displayName = name,
                sizeBytes = target.walkTopDown().filter { it.isFile }.sumOf { it.length() },
            )
        } catch (e: CancellationException) {
            target.deleteRecursively()
            throw e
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

    override suspend fun transcribe(
        modelId: String,
        audio: ByteArray,
        sampleRate: Int,
        language: String?,
        timeout: Duration?,
    ): String = withContext(Dispatchers.IO) {
        if (!ensureInit()) throw TranscriptionException.TranscriptionServiceUnavailable()

        val pcm16 = if (sampleRate == TARGET_SAMPLE_RATE) {
            audio
        } else {
            resamplePcm16(audio, sampleRate, TARGET_SAMPLE_RATE)
        }
        if (pcm16.isEmpty()) throw TranscriptionException.NoSpeechDetected("empty_audio")
        val wavFile = File(context.cacheDir, "asr_${UUID.randomUUID()}.wav")
        wavFile.writeBytes(wrapWav(pcm16, TARGET_SAMPLE_RATE))

        try {
            mutex.withLock {
                val vlm = loadModel(modelId)
                val messages = arrayOf(
                    VlmChatMessage(
                        role = "user",
                        contents = listOf(VlmContent(type = "audio", text = wavFile.absolutePath)),
                    )
                )
                val template = vlm.applyChatTemplate(messages, null, false).getOrThrow()
                val config = GenerationConfig(
                    maxTokens = MAX_TOKENS,
                    audioPaths = arrayOf(wavFile.absolutePath),
                    audioCount = 1,
                )

                val output = StringBuilder()
                coroutineScope {
                    val generation = async {
                        collectText(vlm.generateStreamFlow(template.formattedText, config), output)
                    }
                    val finished = if (timeout == null) {
                        generation.await()
                        true
                    } else {
                        withTimeoutOrNull(timeout) { generation.await() } != null
                    }
                    if (!finished) {
                        vlm.stopStream()
                        generation.cancelAndJoin()
                        throw TranscriptionException.TranscriptionServiceError("Local transcription timed out")
                    }
                }
                val text = cleanTranscript(output.toString())
                if (text.isBlank()) throw TranscriptionException.NoSpeechDetected("empty_transcript")
                text
            }
        } finally {
            wavFile.delete()
        }
    }

    private suspend fun loadModel(modelId: String): VlmWrapper {
        wrapper?.takeIf { loadedModelId == modelId }?.let { return it }
        val paths: ModelPaths = ModelManagerWrapper.getPaths(modelId)
            ?: throw TranscriptionException.TranscriptionRequiresDownload("Model $modelId is not imported")
        if (paths.runtime_id != RuntimeIdValue.QAIRT.value && paths.mmproj_path == null) {
            throw TranscriptionException.TranscriptionServiceError(
                "Model has no audio encoder (mmproj missing)",
                modelUsed = modelId,
            )
        }

        wrapper?.destroy()
        wrapper = null
        loadedModelId = null

        val isQairt = paths.runtime_id == RuntimeIdValue.QAIRT.value
        val created = VlmWrapper.builder()
            .vlmCreateInput(
                VlmCreateInput(
                    model_path = paths.model_path,
                    mmproj_path = paths.mmproj_path,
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

    private suspend fun collectText(flow: Flow<LlmStreamResult>, output: StringBuilder) {
        flow.collect { result ->
            when (result) {
                is LlmStreamResult.Token -> output.append(result.text)
                is LlmStreamResult.Completed -> Unit
                is LlmStreamResult.Error -> throw result.throwable
            }
        }
    }

    /** Qwen-style ASR output can carry special tokens; keep only spoken text. */
    private fun cleanTranscript(raw: String): String =
        raw.replace(Regex("<\\|[^>]*\\|>"), "")
            .replace(Regex("<[^>]*>"), "")
            .trim()

    private fun sanitize(name: String): String {
        val base = name.substringAfterLast('/').substringAfterLast('\\').ifBlank { "model" }
        return base.replace(Regex("[^A-Za-z0-9._-]"), "_")
    }

    /** Extracts a picked zip into [target], keeping its internal layout and rejecting zip-slip. */
    private fun extractZip(zip: DocumentAttachment, target: File) {
        val tempZip = File(context.cacheDir, "model_${UUID.randomUUID()}.zip")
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
