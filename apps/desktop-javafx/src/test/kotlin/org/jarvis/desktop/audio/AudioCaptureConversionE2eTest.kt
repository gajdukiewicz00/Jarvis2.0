package org.jarvis.desktop.audio

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import javax.sound.sampled.AudioFormat
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Prerecorded-fixture end-to-end test of the P0 capture→STT conversion, exercising the SAME
 * `PcmAudioConverter` path `AudioRecorder` streams through — without audio hardware. A synthetic
 * 48 kHz stereo 16-bit sine "utterance" is fed in the SAME frame-sized chunks the recorder reads
 * from the line, and we assert the output is real 16 kHz mono 16-bit PCM that preserves the signal
 * (a live human-mic run remains the only thing this does NOT cover).
 */
class AudioCaptureConversionE2eTest {

    private val nativeFormat = AudioFormat(48_000f, 16, 2, true, false) // 48 kHz stereo LE

    /** Build interleaved 48 kHz stereo 16-bit LE PCM of a sine tone. */
    private fun sineStereo(seconds: Double, freq: Double, amp: Double = 0.6): ByteArray {
        val frames = (48_000 * seconds).toInt()
        val out = ByteArray(frames * 4) // 2 ch * 2 bytes
        var i = 0
        for (n in 0 until frames) {
            val s = (sin(2 * PI * freq * n / 48_000.0) * amp * Short.MAX_VALUE).toInt().toShort()
            // same sample in both channels
            repeat(2) {
                out[i++] = (s.toInt() and 0xFF).toByte()
                out[i++] = ((s.toInt() shr 8) and 0xFF).toByte()
            }
        }
        return out
    }

    private fun rms(pcm16le: ByteArray): Double {
        if (pcm16le.size < 2) return 0.0
        var sumSq = 0.0
        var count = 0
        var i = 0
        while (i + 1 < pcm16le.size) {
            val lo = pcm16le[i].toInt() and 0xFF
            val hi = pcm16le[i + 1].toInt()
            val sample = (hi shl 8) or lo
            val norm = sample.toDouble() / Short.MAX_VALUE
            sumSq += norm * norm
            count++
            i += 2
        }
        return sqrt(sumSq / count)
    }

    @Test
    fun `48k stereo utterance converts to 16k mono PCM preserving the signal`() {
        val native = sineStereo(seconds = 0.5, freq = 220.0) // 0.5s A3 tone
        val resampler = PcmAudioConverter.Resampler(48_000, PcmAudioConverter.TARGET_SAMPLE_RATE)

        // Feed in ~100 ms frame-aligned chunks, like AudioRecorder reads from the line.
        val frameBytes = 4
        val chunkBytes = (48_000 / 10) * frameBytes // 100 ms
        val output = java.io.ByteArrayOutputStream()
        var off = 0
        while (off < native.size) {
            val end = minOf(off + chunkBytes, native.size)
            val chunk = native.copyOfRange(off, end)
            output.write(PcmAudioConverter.nativeToTargetPcm(chunk, nativeFormat, resampler))
            off = end
        }
        val out = output.toByteArray()

        // Output must be whole 16-bit samples.
        assertEquals(0, out.size % 2, "output must be whole 16-bit samples")
        // 0.5 s @ 16 kHz mono ≈ 8000 samples ≈ 16000 bytes (allow small resampler edge slack).
        val samples = out.size / 2
        assertTrue(samples in 7600..8200, "expected ≈8000 samples for 0.5s@16k, got $samples")
        // Signal preserved: a 0.6-amplitude tone should land well above the silence floor.
        val outRms = rms(out)
        assertTrue(outRms > 0.2, "converted tone RMS should be strong, was $outRms")
        // No clipping to full-scale silence/DC.
        assertTrue(outRms < 0.8, "RMS unexpectedly near full-scale (possible clipping), was $outRms")
    }

    @Test
    fun `silence in produces silence out (no fabricated signal)`() {
        val silence = ByteArray(48_000 * 4 / 10) // 100 ms stereo silence
        val resampler = PcmAudioConverter.Resampler(48_000, PcmAudioConverter.TARGET_SAMPLE_RATE)
        val out = PcmAudioConverter.nativeToTargetPcm(silence, nativeFormat, resampler)
        assertTrue(rms(out) < 0.001, "silence must not become non-zero audio")
        assertTrue(out.all { it.toInt() == 0 }, "silence bytes must stay zero")
    }

    @Test
    fun `mono 44_1k source also converts to 16k`() {
        // Prove non-48k, mono native input also lands at 16 kHz.
        val monoFmt = AudioFormat(44_100f, 16, 1, true, false)
        val frames = 4410 // 100 ms
        val pcm = ByteArray(frames * 2)
        var i = 0
        for (n in 0 until frames) {
            val s = (sin(2 * PI * 300.0 * n / 44_100.0) * 0.5 * Short.MAX_VALUE).toInt().toShort()
            pcm[i++] = (s.toInt() and 0xFF).toByte()
            pcm[i++] = ((s.toInt() shr 8) and 0xFF).toByte()
        }
        val resampler = PcmAudioConverter.Resampler(44_100, PcmAudioConverter.TARGET_SAMPLE_RATE)
        val out = PcmAudioConverter.nativeToTargetPcm(pcm, monoFmt, resampler)
        val samples = out.size / 2
        assertTrue(samples in 1500..1700, "100ms@16k ≈1600 samples, got $samples")
        assertTrue(abs(rms(out)) > 0.1, "tone signal must survive 44.1k→16k")
    }
}
