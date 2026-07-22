package org.jarvis.desktop.audio

import org.jarvis.desktop.audio.AudioFormatSupport.OpenFailureClass
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.LineUnavailableException

/**
 * Phase 5 — REAL-OPEN FORMAT PROBE. Locks the failure classification and the rule that selection
 * requires a proven `open()`, not merely `isLineSupported`. Uses fake open seams so no sound card
 * is needed.
 */
class AudioFormatProbeTest {

    private fun fmt(rate: Float, bits: Int, ch: Int) = AudioFormat(rate, bits, ch, true, false)

    // ── failure classification ────────────────────────────────────────────────

    @Test
    fun `DEVICE_BUSY is classified separately from FORMAT_UNSUPPORTED`() {
        val busy = AudioFormatSupport.classifyOpenFailure(
            LineUnavailableException("Device or resource busy")
        )
        val badFormat = AudioFormatSupport.classifyOpenFailure(
            IllegalArgumentException("line with format PCM_SIGNED 48000.0 Hz mono not supported")
        )

        assertEquals(OpenFailureClass.DEVICE_BUSY, busy)
        assertEquals(OpenFailureClass.FORMAT_UNSUPPORTED, badFormat)
        assertNotEquals(busy, badFormat, "a busy device must never be treated as a wrong format")
    }

    @Test
    fun `LineUnavailable generic 'not supported' maps to busy not format`() {
        // Java Sound's generic wording for a busy/unopenable LINE is "not supported" — but on a
        // LineUnavailableException it means the line is busy, NOT that the format is wrong.
        val cls = AudioFormatSupport.classifyOpenFailure(
            LineUnavailableException("line not supported")
        )
        assertEquals(OpenFailureClass.DEVICE_BUSY, cls)
    }

    @Test
    fun `permission and disconnect messages classify distinctly`() {
        assertEquals(
            OpenFailureClass.PERMISSION_DENIED,
            AudioFormatSupport.classifyOpenFailure(SecurityException("access denied"))
        )
        assertEquals(
            OpenFailureClass.PERMISSION_DENIED,
            AudioFormatSupport.classifyOpenFailure(LineUnavailableException("permission denied"))
        )
        assertEquals(
            OpenFailureClass.DEVICE_DISCONNECTED,
            AudioFormatSupport.classifyOpenFailure(LineUnavailableException("no such device"))
        )
        assertEquals(
            OpenFailureClass.UNKNOWN_OPEN_FAILURE,
            AudioFormatSupport.classifyOpenFailure(RuntimeException("something odd"))
        )
    }

    // ── real-open overrides a misleading isLineSupported ──────────────────────

    @Test
    fun `a candidate that metadata-claims support but fails to open is NOT selected`() {
        val f48mono = fmt(48_000f, 16, 1)
        val f48stereo = fmt(48_000f, 16, 2)

        val result = AudioFormatSupport.probeCaptureFormat(
            candidates = listOf(f48mono, f48stereo),
            // The mixer LIES: it claims BOTH are supported (this is the audit bug).
            metadataSupported = { true },
            // But only 48k STEREO actually opens; 48k mono throws (the real device is not mono).
            tryOpen = { fmt -> if (fmt.channels == 1) throw LineUnavailableException("Device or resource busy") }
        )

        assertEquals(f48stereo, result.selected, "the format that TRULY opens wins")
        val monoProbe = result.candidates.first { it.format.channels == 1 }
        assertTrue(monoProbe.metadataSupported, "metadata claimed support (misleading)")
        assertFalse(monoProbe.openProbeSucceeded, "but the real open failed → not selected")
        assertEquals(OpenFailureClass.DEVICE_BUSY, monoProbe.failure)
    }

    @Test
    fun `probe stops at the first format that opens`() {
        val opened = mutableListOf<AudioFormat>()
        val f1 = fmt(48_000f, 16, 1)
        val f2 = fmt(48_000f, 16, 2)
        val f3 = fmt(44_100f, 16, 1)

        val result = AudioFormatSupport.probeCaptureFormat(
            candidates = listOf(f1, f2, f3),
            metadataSupported = { true },
            tryOpen = { fmt -> opened.add(fmt); if (fmt == f1) throw IllegalArgumentException("nope") }
        )

        assertEquals(f2, result.selected)
        assertEquals(listOf(f1, f2), opened, "f3 is never even probed once f2 opens")
        assertEquals(2, result.candidates.size)
    }

    @Test
    fun `probe returns null selected when nothing opens and records every candidate`() {
        val candidates = listOf(fmt(48_000f, 16, 1), fmt(48_000f, 16, 2))
        val result = AudioFormatSupport.probeCaptureFormat(
            candidates = candidates,
            metadataSupported = { false },
            tryOpen = { throw LineUnavailableException("Device or resource busy") }
        )

        assertNull(result.selected)
        assertEquals(2, result.candidates.size)
        assertTrue(result.candidates.all { !it.openProbeSucceeded })
        assertTrue(result.diagnostics().contains("openProbeSucceeded=false"))
    }

    // ── candidate order: never assume T1 is mono ──────────────────────────────

    @Test
    fun `candidate order tries both mono and stereo and never assumes mono`() {
        val candidates = AudioFormatSupport.buildCandidateFormats(advertisedNative = null)

        // The four fixed candidates in order: 48k mono, 48k stereo, 44.1k mono, 44.1k stereo.
        assertEquals(48_000f, candidates[0].sampleRate); assertEquals(1, candidates[0].channels)
        assertEquals(48_000f, candidates[1].sampleRate); assertEquals(2, candidates[1].channels)
        assertEquals(44_100f, candidates[2].sampleRate); assertEquals(1, candidates[2].channels)
        assertEquals(44_100f, candidates[3].sampleRate); assertEquals(2, candidates[3].channels)
        assertTrue(candidates.any { it.channels == 2 }, "stereo must be a candidate (T1 is not assumed mono)")
    }

    @Test
    fun `advertised native format leads the candidate order and dedups`() {
        val advertised = AudioFormat(96_000f, 16, 2, true, false)
        val candidates = AudioFormatSupport.buildCandidateFormats(advertised)

        assertEquals(96_000f, candidates[0].sampleRate, "advertised native is tried first")
        assertEquals(2, candidates[0].channels)
        // No exact duplicate of the leading advertised format further down the list.
        val dupes = candidates.count { it.sampleRate == 96_000f && it.channels == 2 && it.sampleSizeInBits == 16 }
        assertEquals(1, dupes)
    }
}
