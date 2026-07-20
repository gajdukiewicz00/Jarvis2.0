package org.jarvis.desktop.service

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/**
 * Unit coverage for [CommandCaptureDevices.choose] — the PURE selection of the microphone
 * used to RECORD the spoken command after a wake fires.
 *
 * The regression these pin: the command recorder used to open the JVM default line, which on
 * this host resolves to a PLAYBACK device ("alsa_playback.java") that reads pure silence — so
 * the wake fired but the command never transcribed. The selector must never return a playback
 * device and must prefer a real capture mic.
 */
class CommandCaptureDevicesTest {

    private fun device(name: String, index: Int) = WakeWordInputDevice(name, index)

    /** Build a realistic classification the same way production does (playback rejected). */
    private fun classify(vararg names: String): DeviceClassification =
        WakeWordInputDevices.classify(
            names.mapIndexed { i, n -> device(n, i) },
            default = null
        )

    @Test
    fun `never returns a playback device — picks the real mic`() {
        val classification = classify("alsa_playback.java [default]", "T1: USB Audio")

        val chosen = CommandCaptureDevices.choose(classification, selectedName = null)

        assertEquals("T1: USB Audio", chosen?.name)
    }

    @Test
    fun `honours the selected wake mic when it is a real accepted device`() {
        val classification = classify("C4K Microphone", "T1: USB Audio", "PCH Analog")

        val chosen = CommandCaptureDevices.choose(classification, selectedName = "PCH Analog")

        assertEquals("PCH Analog", chosen?.name)
    }

    @Test
    fun `ignores a selected name that is not a real capture device`() {
        val classification = classify("alsa_playback.java [default]", "T1: USB Audio")

        // Selecting the playback device must NOT be honoured — it was rejected, so the
        // resolver falls back to the first accepted real mic.
        val chosen = CommandCaptureDevices.choose(
            classification,
            selectedName = "alsa_playback.java [default]"
        )

        assertEquals("T1: USB Audio", chosen?.name)
    }

    @Test
    fun `falls back to the first accepted mic when nothing is selected`() {
        val classification = classify("T1: USB Audio", "PCH Analog")

        val chosen = CommandCaptureDevices.choose(classification, selectedName = null)

        assertEquals("T1: USB Audio", chosen?.name)
    }

    @Test
    fun `returns the resolved mixerIndex so the caller can open that exact device`() {
        val classification = classify("alsa_playback.java [default]", "T1: USB Audio")

        val chosen = CommandCaptureDevices.choose(classification, selectedName = null)

        // T1 was enumerated at index 1; the resolver must carry that index through so
        // AudioSystem.getMixerInfo()[index] opens the real device (not the default line).
        assertEquals(1, chosen?.mixerIndex)
    }

    @Test
    fun `matches the sidecar device to the Java Sound mixer by ALSA card,device token`() {
        // The wake word runs on the sidecar (PortAudio) name; the recorder must find the SAME
        // physical mic under Java Sound's differently-formatted name via the shared "3,0" token.
        val classification = classify("PCH [plughw:0,0]", "T1 [plughw:3,0]")

        val chosen = CommandCaptureDevices.choose(
            classification,
            selectedName = "T1: USB Audio (hw:3,0)"
        )

        assertEquals("T1 [plughw:3,0]", chosen?.name)
    }

    @Test
    fun `matches by leading label token when no hw id is present`() {
        val classification = classify("PCH [plughw:0,0]", "T1 [plughw:3,0]")

        val chosen = CommandCaptureDevices.choose(classification, selectedName = "T1: USB Audio")

        assertEquals("T1 [plughw:3,0]", chosen?.name)
    }

    @Test
    fun `auto selection falls back to the first accepted mic`() {
        val classification = classify("T1 [plughw:3,0]", "PCH [plughw:0,0]")

        val chosen = CommandCaptureDevices.choose(classification, selectedName = "Auto")

        assertEquals("T1 [plughw:3,0]", chosen?.name)
    }

    @Test
    fun `returns null when there is no real capture device`() {
        val classification = classify("alsa_playback.java [default]", "HDMI Output")

        val chosen = CommandCaptureDevices.choose(classification, selectedName = "anything")

        // No accepted mic → caller must refuse to record (never open a playback line).
        assertNull(chosen)
    }
}
