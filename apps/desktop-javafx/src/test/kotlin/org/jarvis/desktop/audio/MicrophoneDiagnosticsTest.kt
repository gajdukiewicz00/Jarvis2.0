package org.jarvis.desktop.audio

import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The diagnostic must be safe to run headless (no devices, or only virtual ones) — it enumerates
 * mixers without opening lines, so it never throws and always classifies playback devices as
 * non-capture.
 */
class MicrophoneDiagnosticsTest {

    @Test
    fun `scan runs headless without throwing and returns a list`() {
        val reports = MicrophoneDiagnostics.scan()
        assertNotNull(reports)
        // Any device whose name looks like playback must be marked non-capture with a REJECTED note.
        reports.filter { it.name.lowercase().contains("playback") }.forEach {
            assertTrue(!it.canCapture, "playback device '${it.name}' must not be capture")
            assertTrue(it.note.contains("REJECTED"), "playback device must be flagged REJECTED")
        }
    }

    @Test
    fun `render produces a non-empty diagnostic string`() {
        val text = MicrophoneDiagnostics.render()
        assertTrue(text.startsWith("microphone.diagnostics"), "render header present")
    }
}
