package org.jarvis.desktop.audio

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem

/**
 * Tests the pure format-selection logic ([AudioFormatSupport.pickCaptureFormat] / [isTargetFormat]).
 * The mixer-based negotiation is exercised at runtime; here we lock the preference ordering that
 * makes a USB mic's native format win over the (unsupported-to-open) 16 kHz mono target.
 */
class AudioFormatSupportTest {

    private fun fmt(rate: Float, bits: Int, ch: Int, signed: Boolean = true, be: Boolean = false) =
        AudioFormat(rate, bits, ch, signed, be)

    @Test
    fun `prefers 48k over 44_1k and 16k`() {
        val picked = AudioFormatSupport.pickCaptureFormat(
            listOf(fmt(16000f, 16, 1), fmt(44100f, 16, 2), fmt(48000f, 16, 2)),
        )
        assertNotNull(picked)
        assertEquals(48000f, picked!!.sampleRate)
    }

    @Test
    fun `prefers mono over stereo at the same rate`() {
        val picked = AudioFormatSupport.pickCaptureFormat(
            listOf(fmt(48000f, 16, 2), fmt(48000f, 16, 1)),
        )
        assertEquals(1, picked!!.channels)
    }

    @Test
    fun `prefers 16-bit over 24-bit at the same rate and channels`() {
        val picked = AudioFormatSupport.pickCaptureFormat(
            listOf(fmt(48000f, 24, 1), fmt(48000f, 16, 1)),
        )
        assertEquals(16, picked!!.sampleSizeInBits)
    }

    @Test
    fun `rejects formats with unspecified rate or bits`() {
        val notSpecified = AudioSystem.NOT_SPECIFIED.toFloat()
        val picked = AudioFormatSupport.pickCaptureFormat(
            listOf(fmt(notSpecified, 16, 1), fmt(-1f, 16, 1)),
        )
        assertNull(picked)
    }

    @Test
    fun `empty advertised list yields null`() {
        assertNull(AudioFormatSupport.pickCaptureFormat(emptyList()))
    }

    @Test
    fun `isTargetFormat true only for 16k mono 16-bit signed LE`() {
        assertTrue(AudioFormatSupport.isTargetFormat(fmt(16000f, 16, 1)))
        assertFalse(AudioFormatSupport.isTargetFormat(fmt(48000f, 16, 1))) // wrong rate
        assertFalse(AudioFormatSupport.isTargetFormat(fmt(16000f, 16, 2))) // stereo
        assertFalse(AudioFormatSupport.isTargetFormat(fmt(16000f, 16, 1, be = true))) // big-endian
    }
}
