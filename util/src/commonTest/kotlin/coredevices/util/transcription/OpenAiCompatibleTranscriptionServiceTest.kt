package coredevices.util.transcription

import coredevices.util.CoreConfig
import coredevices.util.CoreConfigFlow
import coredevices.util.STTConfig
import coredevices.util.models.CloudAsrBackend
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class OpenAiCompatibleTranscriptionServiceTest {

    private val backend = CloudAsrBackend.OpenAiCompatible(
        url = "https://asr.example/v1/audio/transcriptions",
        apiKey = "secret",
        model = "whisper-large",
    )

    private fun service(
        backend: CloudAsrBackend = this.backend,
        request: (HttpRequestData) -> Unit = {},
    ): OpenAiCompatibleTranscriptionService {
        val configFlow = CoreConfigFlow(
            MutableStateFlow(CoreConfig(sttConfig = STTConfig(cloudBackend = backend)))
        )
        val client = HttpClient(
            MockEngine { data ->
                request(data)
                respond(
                    content = """{"text":"hello world"}""",
                    status = HttpStatusCode.OK,
                    headers = headersOf(HttpHeaders.ContentType, "application/json"),
                )
            }
        )
        return OpenAiCompatibleTranscriptionService(configFlow, client)
    }

    private suspend fun OpenAiCompatibleTranscriptionService.transcribeText(): TranscriptionSessionStatus.Transcription =
        transcribe(
            audioStreamFrames = flowOf(ByteArray(3200)),
            sampleRate = 16_000,
        ).filterIsInstance<TranscriptionSessionStatus.Transcription>().first()

    @Test
    fun postsToConfiguredEndpointWithBearerToken() = runTest {
        var captured: HttpRequestData? = null
        val result = service(request = { captured = it }).transcribeText()

        assertEquals("hello world", result.text)
        assertEquals("whisper-large", result.modelUsed)
        assertEquals(HttpMethod.Post, captured?.method)
        assertEquals(backend.url, captured?.url?.toString())
        assertEquals("Bearer secret", captured?.headers?.get(HttpHeaders.Authorization))
    }

    @Test
    fun unavailableWithoutUrl() = runTest {
        val service = service(backend = CloudAsrBackend.OpenAiCompatible(url = ""))
        assertFalse(service.isAvailable())
        assertFailsWith<TranscriptionException.TranscriptionServiceUnavailable> {
            service.transcribe(audioStreamFrames = flowOf(ByteArray(3200)), sampleRate = 16_000).toList()
        }
    }

    @Test
    fun reportsServerErrorDetail() = runTest {
        val configFlow = CoreConfigFlow(
            MutableStateFlow(CoreConfig(sttConfig = STTConfig(cloudBackend = backend)))
        )
        val client = HttpClient(
            MockEngine {
                respond(
                    content = """{"error":{"message":"bad key"}}""",
                    status = HttpStatusCode.Unauthorized,
                    headers = headersOf(HttpHeaders.ContentType, "application/json"),
                )
            }
        )
        val service = OpenAiCompatibleTranscriptionService(configFlow, client)
        val error = assertFailsWith<TranscriptionException.TranscriptionServiceError> {
            service.transcribe(audioStreamFrames = flowOf(ByteArray(3200)), sampleRate = 16_000).toList()
        }
        assertTrue("bad key" in error.message.orEmpty())
    }

    @Test
    fun availableWhenConfigured() = runTest {
        assertTrue(service().isAvailable())
    }
}
