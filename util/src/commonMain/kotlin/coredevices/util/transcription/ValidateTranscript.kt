package coredevices.util.transcription

private val nonSpeechRegex = "\\[[^\\]]*\\]|\\([^)]*\\)".toRegex()

/**
 * Throws [TranscriptionException.NoSpeechDetected] if [text] is blank or contains no usable speech
 * (only noise / non-speech tokens / stutters). Returns normally otherwise.
 *
 * Used both as the final guard on a transcription result and, for [coredevices.util.models.CactusSTTMode.LocalFirst],
 * to treat an empty local result as a failure that triggers the remote fallback (HARD-324).
 */
internal fun validateContainsSpeech(text: String?, modelUsed: String?) {
    when {
        text.isNullOrBlank() ->
            throw TranscriptionException.NoSpeechDetected("empty_result", modelUsed = modelUsed)
        text.length < 2 ->
            throw TranscriptionException.NoSpeechDetected("too_short", modelUsed = modelUsed)
        text.replace(nonSpeechRegex, "").isBlank() ->
            throw TranscriptionException.NoSpeechDetected("non_speech_tokens", modelUsed = modelUsed)
        text.replace("s*", "").lowercase().count { it.isLetterOrDigit() } < 2 ->
            throw TranscriptionException.NoSpeechDetected("stutters_or_noise", modelUsed = modelUsed)
    }
}
