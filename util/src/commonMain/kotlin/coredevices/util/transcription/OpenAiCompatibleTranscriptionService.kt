package coredevices.util.transcription

import co.touchlab.kermit.Logger
import coredevices.util.AudioEncoding
import coredevices.util.CoreConfigFlow
import coredevices.util.models.CloudAsrBackend
import io.ktor.client.HttpClient
import io.ktor.client.request.forms.MultiPartFormDataContent
import io.ktor.client.request.forms.formData
import io.ktor.client.request.headers
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.io.IOException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.time.Duration

/**
 * Single-shot transcription against a user-supplied OpenAI-compatible endpoint
 * (`POST <url>` with `file`, `model`, `language` and `response_format=json`).
 *
 * Used for the cloud leg when [CloudAsrBackend.OpenAiCompatible] is configured; the endpoint,
 * key and model live in [coredevices.util.STTConfig.cloudBackend] and are read per request so
 * edits apply without a restart.
 */
class OpenAiCompatibleTranscriptionService(
    private val coreConfigFlow: CoreConfigFlow,
    private val client: HttpClient = HttpClient(),
) : TranscriptionService {
    companion object {
        private val logger = Logger.withTag("OpenAiCompatibleTranscriptionService")
        private const val TARGET_SAMPLE_RATE = 16_000
        private const val DEFAULT_MODEL = "whisper-1"
        private val json = Json { ignoreUnknownKeys = true }
    }

    @Serializable
    private data class TranscriptionResponse(val text: String? = null)

    @Serializable
    private data class ErrorResponse(val error: ErrorDetail? = null)

    @Serializable
    private data class ErrorDetail(val message: String? = null)

    override val onInitialized: Channel<Boolean> = Channel()

    private fun configured(): CloudAsrBackend.OpenAiCompatible? =
        (coreConfigFlow.value.sttConfig.cloudBackend as? CloudAsrBackend.OpenAiCompatible)
            ?.takeIf { it.isConfigured }

    override suspend fun isAvailable(): Boolean = configured() != null

    override suspend fun transcribe(
        audioStreamFrames: Flow<ByteArray>?,
        sampleRate: Int,
        language: STTLanguage,
        conversationContext: STTConversationContext?,
        dictionaryContext: List<String>?,
        contentContext: String?,
        encoding: AudioEncoding,
        initialTimeout: Duration?,
        totalTimeout: Duration?,
    ): Flow<TranscriptionSessionStatus> = flow {
        val backend = configured()
            ?: throw TranscriptionException.TranscriptionServiceUnavailable(DEFAULT_MODEL)
        if (audioStreamFrames == null) {
            throw TranscriptionException.TranscriptionServiceError(
                "Custom ASR requires audio stream frames",
                modelUsed = backend.model,
            )
        }

        emit(TranscriptionSessionStatus.Open)

        val raw = audioStreamFrames.concatenate()
        val pcm16 = raw.toPcm16(encoding)
        val resampled = resamplePcm16(pcm16, sampleRate, TARGET_SAMPLE_RATE)
        if (resampled.isEmpty()) {
            throw TranscriptionException.NoSpeechDetected("empty_audio", modelUsed = backend.model)
        }
        val wav = wrapWav(resampled, TARGET_SAMPLE_RATE)
        val model = backend.model.ifBlank { DEFAULT_MODEL }

        val response = try {
            client.post(backend.url) {
                headers {
                    if (!backend.apiKey.isNullOrBlank()) {
                        append(HttpHeaders.Authorization, "Bearer ${backend.apiKey}")
                    }
                }
                setBody(
                    MultiPartFormDataContent(
                        formData {
                            append("file", wav, Headers.build {
                                append(HttpHeaders.ContentType, "audio/wav")
                                append(HttpHeaders.ContentDisposition, "filename=\"audio.wav\"")
                            })
                            append("model", model)
                            append("response_format", "json")
                            if (language is STTLanguage.Specific) {
                                language.languageCodes.firstOrNull()?.let { append("language", it) }
                            }
                        }
                    )
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            logger.e(e) { "Custom ASR network error: ${e.message}" }
            throw TranscriptionException.TranscriptionNetworkError(e, modelUsed = model)
        } catch (e: Exception) {
            logger.e(e) { "Custom ASR request failed: ${e.message}" }
            throw TranscriptionException.TranscriptionServiceError(
                "Custom ASR request failed: ${e.message}",
                cause = e,
                modelUsed = model,
            )
        }

        val text = response.parseText(model)
        if (text.isBlank()) {
            throw TranscriptionException.NoSpeechDetected("empty_transcript", modelUsed = model)
        }
        emit(TranscriptionSessionStatus.Transcription(text.trim(), model))
    }

    private suspend fun HttpResponse.parseText(model: String): String {
        val body = runCatching { bodyAsText() }.getOrNull().orEmpty()
        if (!status.isSuccess()) {
            val detail = runCatching {
                json.decodeFromString<ErrorResponse>(body).error?.message
            }.getOrNull()
            throw TranscriptionException.TranscriptionServiceError(
                "Custom ASR error (${status.value}): ${detail ?: body.take(200)}",
                modelUsed = model,
            )
        }
        val parsed = runCatching { json.decodeFromString<TranscriptionResponse>(body) }.getOrNull()
            ?: throw TranscriptionException.TranscriptionServiceError(
                "Custom ASR returned an unparseable response",
                modelUsed = model,
            )
        return parsed.text.orEmpty()
    }
}
