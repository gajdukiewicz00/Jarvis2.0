package org.jarvis.desktop.audio

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import javax.sound.sampled.AudioFormat
import kotlin.math.abs

/**
 * Deterministic conversion tests for the P0 audio fix. These prove the native→STT conversion
 * (down-mix, resample, format decode, byte order) is real and correct — the exact logic that lets
 * a 48 kHz stereo USB mic feed 16 kHz mono PCM to Vosk. No audio hardware is touched.
 */
class PcmAudioConverterTest {

    private fun leBytes(vararg samples: Int): ByteArray {
        val out = ByteArray(samples.size * 2)
        var i = 0
        for (s in samples) {
            out[i++] = (s and 0xFF).toByte()
            out[i++] = ((s shr 8) and 0xFF).toByte()
        }
        return out
    }

    @Test
    fun `16-bit mono little-endian decodes to identical samples`() {
        val fmt = AudioFormat(48000f, 16, 1, true, false)
        val bytes = leBytes(0, 1000, -1000, 32767, -32768)
        val mono = PcmAudioConverter.decodeToMonoPcm16(bytes, fmt)
        assertEquals(listOf<Short>(0, 1000, -1000, 32767, -32768), mono.toList())
    }

    @Test
    fun `stereo down-mixes by averaging the two channels`() {
        val fmt = AudioFormat(48000f, 16, 2, true, false)
        // frames: L,R = (1000,2000) -> 1500 ; (-1000,-3000) -> -2000 ; (100,-100) -> 0
        val bytes = leBytes(1000, 2000, -1000, -3000, 100, -100)
        val mono = PcmAudioConverter.decodeToMonoPcm16(bytes, fmt)
        assertEquals(listOf<Short>(1500, -2000, 0), mono.toList())
    }

    @Test
    fun `stereo down-mix of full-scale opposite channels never clips`() {
        val fmt = AudioFormat(48000f, 16, 2, true, false)
        val bytes = leBytes(32767, -32768) // one frame, extreme L/R
        val mono = PcmAudioConverter.decodeToMonoPcm16(bytes, fmt)
        assertEquals(1, mono.size)
        assertTrue(abs(mono[0].toInt()) <= 1) { "avg of +full/-full must be ~0, was ${mono[0]}" }
    }

    @Test
    fun `8-bit unsigned PCM is centered around zero`() {
        val fmt = AudioFormat(AudioFormat.Encoding.PCM_UNSIGNED, 8000f, 8, 1, 1, 8000f, false)
        // 128 = silence -> 0 ; 255 -> ~ +full ; 0 -> ~ -full
        val bytes = byteArrayOf(128.toByte(), 255.toByte(), 0.toByte())
        val mono = PcmAudioConverter.decodeToMonoPcm16(bytes, fmt)
        assertEquals(0, mono[0].toInt())
        assertTrue(mono[1] > 32000, "255 should map near +full, was ${mono[1]}")
        assertTrue(mono[2] < -32000, "0 should map near -full, was ${mono[2]}")
    }

    @Test
    fun `big-endian 16-bit decodes correctly`() {
        val le = AudioFormat(48000f, 16, 1, true, false)
        val be = AudioFormat(48000f, 16, 1, true, true)
        val value = 12345
        val leB = leBytes(value)
        val beB = byteArrayOf(leB[1], leB[0]) // swap bytes
        assertEquals(
            PcmAudioConverter.decodeToMonoPcm16(leB, le).toList(),
            PcmAudioConverter.decodeToMonoPcm16(beB, be).toList(),
        )
    }

    @Test
    fun `resampler 48k to 16k keeps every third sample and preserves endpoints`() {
        val r = PcmAudioConverter.Resampler(48000, 16000)
        // ramp 0..11 ; expect ~ every 3rd sample (0,3,6,9)
        val input = ShortArray(12) { it.toShort() }
        val out = r.resample(input)
        // 12 input @ ratio 3 -> ~4 output; values are the decimated ramp.
        assertTrue(out.size in 3..5, "expected ~4 samples, got ${out.size}")
        assertEquals(0, out[0].toInt())
        assertEquals(3, out[1].toInt())
        assertEquals(6, out[2].toInt())
    }

    @Test
    fun `resampler is continuous across chunk boundaries`() {
        // Same ramp split into two chunks must resample the same as one chunk.
        val whole = ShortArray(24) { it.toShort() }
        val single = PcmAudioConverter.Resampler(48000, 16000).resample(whole)

        val streamed = PcmAudioConverter.Resampler(48000, 16000)
        val a = streamed.resample(whole.copyOfRange(0, 10))
        val b = streamed.resample(whole.copyOfRange(10, 24))
        val joined = a + b

        // The streamed output must match the single-shot output within one sample of length and value.
        assertTrue(abs(joined.size - single.size) <= 1, "len ${joined.size} vs ${single.size}")
        val n = minOf(joined.size, single.size)
        for (i in 0 until n) {
            assertTrue(abs(joined[i] - single[i]) <= 1, "sample $i: ${joined[i]} vs ${single[i]}")
        }
    }

    @Test
    fun `identity resampler at equal rates returns input unchanged`() {
        val r = PcmAudioConverter.Resampler(16000, 16000)
        val input = ShortArray(8) { (it * 100).toShort() }
        assertEquals(input.toList(), r.resample(input).toList())
    }

    @Test
    fun `full native to target pipeline produces even-length 16k mono bytes`() {
        val native = AudioFormat(48000f, 16, 2, true, false) // 48k stereo
        val resampler = PcmAudioConverter.Resampler(48000, 16000)
        // 300 stereo frames = 30 ms of audio -> ~10 ms @16k mono -> ~160 samples -> ~320 bytes
        val frames = 300
        val bytes = ByteArray(frames * 4)
        val out = PcmAudioConverter.nativeToTargetPcm(bytes, native, resampler)
        assertEquals(0, out.size % 2, "output must be whole 16-bit samples")
        assertTrue(out.size in 180..220 * 2, "≈16k/48k of 300 frames, got ${out.size} bytes")
    }

    @Test
    fun `empty input yields empty output`() {
        val native = AudioFormat(48000f, 16, 2, true, false)
        val r = PcmAudioConverter.Resampler(48000, 16000)
        assertEquals(0, PcmAudioConverter.nativeToTargetPcm(ByteArray(0), native, r).size)
    }

    @Test
    fun `shorts to little-endian bytes round-trips`() {
        val samples = shortArrayOf(0, 258, -1) // 0x0000, 0x0102, 0xFFFF
        val bytes = PcmAudioConverter.shortsToLittleEndianBytes(samples)
        assertEquals(listOf(0, 0, 2, 1, 0xFF, 0xFF), bytes.map { it.toInt() and 0xFF })
    }
}
