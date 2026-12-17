package coredevices.util.models

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Where the cloud leg of speech recognition goes. */
@Serializable
sealed interface CloudAsrBackend {
    /** The built-in Core service (Wispr Flow, with Kirinki as backup). */
    @Serializable
    @SerialName("core")
    data object Core : CloudAsrBackend

    /** A user-supplied OpenAI-compatible transcription endpoint. */
    @Serializable
    @SerialName("openai")
    data class OpenAiCompatible(
        val url: String = "",
        val apiKey: String? = null,
        val model: String = "whisper-1",
    ) : CloudAsrBackend

    val isConfigured: Boolean
        get() = when (this) {
            Core -> true
            is OpenAiCompatible -> url.isNotBlank()
        }
}
