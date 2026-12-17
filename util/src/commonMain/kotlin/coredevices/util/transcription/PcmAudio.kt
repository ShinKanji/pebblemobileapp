package coredevices.util.transcription

import coredevices.util.AudioEncoding
import kotlinx.coroutines.flow.Flow

private const val WAV_HEADER_BYTES = 44

/** Collect a frame stream into a single buffer. */
internal suspend fun Flow<ByteArray>.concatenate(): ByteArray {
    val chunks = mutableListOf<ByteArray>()
    var total = 0
    collect { chunk ->
        chunks += chunk
        total += chunk.size
    }
    val out = ByteArray(total)
    var offset = 0
    for (chunk in chunks) {
        chunk.copyInto(out, offset)
        offset += chunk.size
    }
    return out
}

/** Normalize captured audio into little-endian 16-bit PCM. */
internal fun ByteArray.toPcm16(encoding: AudioEncoding): ByteArray = when (encoding) {
    AudioEncoding.PCM_16BIT -> this
    AudioEncoding.PCM_FLOAT_32BIT -> {
        val sampleCount = size / 4
        val out = ByteArray(sampleCount * 2)
        for (i in 0 until sampleCount) {
            val b = i * 4
            val bits = (this[b].toInt() and 0xFF) or
                ((this[b + 1].toInt() and 0xFF) shl 8) or
                ((this[b + 2].toInt() and 0xFF) shl 16) or
                ((this[b + 3].toInt() and 0xFF) shl 24)
            val sample = (Float.fromBits(bits) * 32767f).toInt().coerceIn(-32768, 32767)
            out[i * 2] = (sample and 0xFF).toByte()
            out[i * 2 + 1] = (sample shr 8).toByte()
        }
        out
    }
}

/** Linear-interpolation resampler for mono 16-bit PCM. */
internal fun resamplePcm16(input: ByteArray, inputRate: Int, outputRate: Int): ByteArray {
    if (inputRate == outputRate) return input

    val inputSamples = input.size / 2
    val outputSamples = (inputSamples.toLong() * outputRate / inputRate).toInt()
    val output = ByteArray(outputSamples * 2)

    for (i in 0 until outputSamples) {
        val srcPos = i.toDouble() * (inputSamples - 1) / (outputSamples - 1).coerceAtLeast(1)
        val srcIndex = srcPos.toInt().coerceIn(0, inputSamples - 2)
        val frac = srcPos - srcIndex

        val s0 = readPcm16Sample(input, srcIndex)
        val s1 = readPcm16Sample(input, srcIndex + 1)
        val interpolated = (s0 + (s1 - s0) * frac).toInt().coerceIn(-32768, 32767).toShort()

        output[i * 2] = (interpolated.toInt() and 0xFF).toByte()
        output[i * 2 + 1] = (interpolated.toInt() shr 8).toByte()
    }

    return output
}

/** Prepend a canonical 44-byte PCM WAV header to mono 16-bit samples. */
internal fun wrapWav(pcm16: ByteArray, sampleRate: Int): ByteArray {
    val channels = 1
    val bitsPerSample = 16
    val byteRate = sampleRate * channels * bitsPerSample / 8
    val blockAlign = channels * bitsPerSample / 8
    val out = ByteArray(WAV_HEADER_BYTES + pcm16.size)

    fun ascii(offset: Int, s: String) {
        for (i in s.indices) out[offset + i] = s[i].code.toByte()
    }
    fun le32(offset: Int, value: Int) {
        out[offset] = (value and 0xFF).toByte()
        out[offset + 1] = ((value shr 8) and 0xFF).toByte()
        out[offset + 2] = ((value shr 16) and 0xFF).toByte()
        out[offset + 3] = ((value shr 24) and 0xFF).toByte()
    }
    fun le16(offset: Int, value: Int) {
        out[offset] = (value and 0xFF).toByte()
        out[offset + 1] = ((value shr 8) and 0xFF).toByte()
    }

    ascii(0, "RIFF")
    le32(4, 36 + pcm16.size)
    ascii(8, "WAVE")
    ascii(12, "fmt ")
    le32(16, 16)                 // PCM fmt chunk size
    le16(20, 1)                  // audio format = PCM
    le16(22, channels)
    le32(24, sampleRate)
    le32(28, byteRate)
    le16(32, blockAlign)
    le16(34, bitsPerSample)
    ascii(36, "data")
    le32(40, pcm16.size)
    pcm16.copyInto(out, WAV_HEADER_BYTES)
    return out
}

private fun readPcm16Sample(data: ByteArray, sampleIndex: Int): Double {
    val byteIndex = sampleIndex * 2
    val value = (data[byteIndex].toInt() and 0xFF) or (data[byteIndex + 1].toInt() shl 8)
    return value.toShort().toDouble()
}
