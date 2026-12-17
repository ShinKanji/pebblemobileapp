package coredevices.util.transcription

import coredevices.util.AudioEncoding
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

class PcmAudioTest {

    @Test
    fun wavHeaderWrapsPayload() {
        val pcm = ByteArray(16) { it.toByte() }
        val wav = wrapWav(pcm, sampleRate = 16_000)

        assertEquals(44 + pcm.size, wav.size)
        assertEquals("RIFF", wav.decodeToString(0, 4))
        assertEquals("WAVE", wav.decodeToString(8, 12))
        assertEquals("fmt ", wav.decodeToString(12, 16))
        assertEquals("data", wav.decodeToString(36, 40))
        assertContentEquals(pcm, wav.copyOfRange(44, wav.size))
    }

    @Test
    fun resampleKeepsRate() {
        val pcm = ByteArray(320)
        assertContentEquals(pcm, resamplePcm16(pcm, 16_000, 16_000))
    }

    @Test
    fun resampleHalvesSampleCount() {
        val pcm = ByteArray(320)
        assertEquals(160, resamplePcm16(pcm, 16_000, 8_000).size)
    }

    @Test
    fun floatSamplesConvertToPcm16() {
        // One float sample of 0.5 -> 16383 (little endian: 0xFF, 0x3F)
        val bits = 0.5f.toBits()
        val input = byteArrayOf(
            (bits and 0xFF).toByte(),
            ((bits shr 8) and 0xFF).toByte(),
            ((bits shr 16) and 0xFF).toByte(),
            ((bits shr 24) and 0xFF).toByte(),
        )
        val out = input.toPcm16(AudioEncoding.PCM_FLOAT_32BIT)
        assertEquals(2, out.size)
        assertEquals(16383.toShort(), ((out[0].toInt() and 0xFF) or (out[1].toInt() shl 8)).toShort())
    }
}
