package org.jarvis.desktop.service

import org.jarvis.desktop.service.wake.AudioStateSnapshot
import org.jarvis.desktop.service.wake.ReleaseMicrophoneResult
import org.jarvis.desktop.service.wake.SidecarHealth
import org.jarvis.desktop.service.wake.StartEngineRequest
import org.jarvis.desktop.service.wake.StartEngineResponse
import org.jarvis.desktop.service.wake.WakeEvent
import org.jarvis.desktop.service.wake.WakeSidecarClient
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.Closeable
import java.util.concurrent.atomic.AtomicInteger

/**
 * Phase 4 + Phase 7 — the microphone hand-off state machine. Every scenario runs against a FAKE
 * sidecar client and fake open/close seams (no real hardware, no network), covering the Phase-11
 * cases the coordinator owns: token gating, single-owner ownership, close-before-resume ordering,
 * LISTENING-gated completion, and crash recovery.
 */
class MicrophoneHandoffCoordinatorTest {

    /** Fake sidecar: controllable audio-state + resume/release recording, shared call-order log. */
    private class FakeHandoffSidecar(
        var state: AudioStateSnapshot? =
            AudioStateSnapshot("LISTENING", streamOpen = false, listening = true),
        val order: MutableList<String> = mutableListOf()
    ) : WakeSidecarClient {
        var resumeCalls = 0
        var releaseCalls = 0
        var resumeResult = true

        override fun health() = SidecarHealth(true)
        override fun devices(): List<String> = emptyList()
        override fun startEngine(request: StartEngineRequest) = StartEngineResponse(true, 200, null)
        override fun stopEngine() = true
        override fun pause() = true
        override fun resume(): Boolean {
            resumeCalls++
            order.add("resume")
            return resumeResult
        }
        override fun openEvents(onEvent: (String) -> Unit, onError: (Throwable) -> Unit) = Closeable { }
        override fun diagnostics() = null
        override fun audioState(): AudioStateSnapshot? = state
        override fun releaseMicrophone(): ReleaseMicrophoneResult {
            releaseCalls++
            return ReleaseMicrophoneResult(success = true, state = "MIC_RELEASED", streamOpen = false)
        }
    }

    private fun coordinator(
        sidecar: FakeHandoffSidecar = FakeHandoffSidecar(),
        openCommandMic: () -> Boolean = { true },
        closeCommandMic: () -> Unit = { },
        isRecorderActive: () -> Boolean = { false }
    ): MicrophoneHandoffCoordinator {
        var clock = 0L
        return MicrophoneHandoffCoordinator(
            sidecar = sidecar,
            openCommandMic = openCommandMic,
            closeCommandMic = closeCommandMic,
            isRecorderActive = isRecorderActive,
            nowMs = { clock },
            sleepMs = { clock += it },
            listeningWaitMs = 50L,
            listeningPollMs = 5L
        )
    }

    private fun wake(micReleased: Boolean, token: String?, device: String? = "T1") =
        WakeEvent("openwakeword", "hey_jarvis", 0.9, device, "t", micReleased, token, "evt-1")

    // ── (1) wake without mic release → rejected, no capture ───────────────────

    @Test
    fun `wake without micReleased is rejected and never opens the mic`() {
        val opens = AtomicInteger()
        val coord = coordinator(openCommandMic = { opens.incrementAndGet(); true }).also { it.markSidecarListening() }

        val r = coord.onWakeEvent(wake(micReleased = false, token = "tok1"))

        assertFalse(r.accepted)
        assertEquals("mic_not_released", r.reason)
        assertEquals(0, opens.get(), "no capture")
        assertEquals(MicOwner.WAKE_SIDECAR, coord.currentOwner, "sidecar keeps ownership")
    }

    // ── (2) release + fresh token → capture starts ────────────────────────────

    @Test
    fun `wake with release and fresh token opens the command mic and owns it`() {
        val opens = AtomicInteger()
        val coord = coordinator(openCommandMic = { opens.incrementAndGet(); true }, isRecorderActive = { true })
            .also { it.markSidecarListening() }

        val r = coord.onWakeEvent(wake(micReleased = true, token = "tok1"))

        assertTrue(r.accepted)
        assertEquals(1, opens.get())
        assertEquals(MicOwner.COMMAND_DESKTOP, coord.currentOwner)
    }

    // ── (3) stale token → rejected ────────────────────────────────────────────

    @Test
    fun `a replayed release token is rejected as stale`() {
        val sidecar = FakeHandoffSidecar()
        val coord = coordinator(sidecar, isRecorderActive = { true }).also { it.markSidecarListening() }

        assertTrue(coord.onWakeEvent(wake(true, "tok1")).accepted)
        assertEquals(MicOwner.WAKE_SIDECAR, coord.onCommandComplete("done").owner)

        val r = coord.onWakeEvent(wake(true, "tok1")) // same token again
        assertFalse(r.accepted)
        assertEquals("stale_release_token", r.reason)
    }

    @Test
    fun `a fresh token after a completed command is accepted again`() {
        val coord = coordinator(isRecorderActive = { true }).also { it.markSidecarListening() }
        assertTrue(coord.onWakeEvent(wake(true, "tok1")).accepted)
        coord.onCommandComplete("done")
        assertTrue(coord.onWakeEvent(wake(true, "tok2")).accepted, "a new token is honored")
    }

    // ── (8) command cleanup closes the line ───────────────────────────────────

    @Test
    fun `command completion closes the desktop line and verifies it`() {
        val closes = AtomicInteger()
        var recorderActive = true
        val coord = coordinator(
            closeCommandMic = { closes.incrementAndGet(); recorderActive = false },
            isRecorderActive = { recorderActive }
        ).also { it.markSidecarListening() }

        coord.onWakeEvent(wake(true, "tok1"))
        val r = coord.onCommandComplete("done")

        assertEquals(1, closes.get(), "the line is closed on completion")
        assertFalse(recorderActive, "and verified closed")
        assertTrue(r.accepted)
        assertEquals(MicOwner.WAKE_SIDECAR, coord.currentOwner)
    }

    // ── (9) resume requested only AFTER the desktop line closes ───────────────

    @Test
    fun `sidecar resume is requested strictly after the desktop line is closed`() {
        val order = mutableListOf<String>()
        val sidecar = FakeHandoffSidecar(order = order)
        val coord = coordinator(
            sidecar,
            closeCommandMic = { order.add("close") },
            isRecorderActive = { false }
        ).also { it.markSidecarListening() }

        coord.onWakeEvent(wake(true, "tok1"))
        coord.onCommandComplete("done")

        assertEquals(listOf("close", "resume"), order, "close must precede resume")
    }

    // ── (10) handoff completes ONLY after the sidecar LISTENING ack ────────────

    @Test
    fun `handoff is not declared complete until the sidecar acks LISTENING`() {
        val sidecar = FakeHandoffSidecar(
            // Sidecar released but has NOT resumed listening yet, and never does within the wait.
            state = AudioStateSnapshot("MIC_RELEASED", streamOpen = false, listening = false)
        )
        val coord = coordinator(sidecar, isRecorderActive = { true }).also { it.markSidecarListening() }
        coord.onWakeEvent(wake(true, "tok1"))

        val r = coord.onCommandComplete("done")

        assertFalse(r.accepted, "no LISTENING ack → not declared complete")
        assertEquals("listening_unconfirmed", r.reason)
        assertTrue(sidecar.resumeCalls >= 1, "resume was still requested")
        // Ownership is relinquished anyway so the sidecar can recover on its own (never stuck).
        assertEquals(MicOwner.WAKE_SIDECAR, coord.currentOwner)
    }

    @Test
    fun `handoff completes when the sidecar reports LISTENING`() {
        val sidecar = FakeHandoffSidecar(
            state = AudioStateSnapshot("LISTENING", streamOpen = false, listening = true)
        )
        val coord = coordinator(sidecar, isRecorderActive = { true }).also { it.markSidecarListening() }
        coord.onWakeEvent(wake(true, "tok1"))

        val r = coord.onCommandComplete("done")

        assertTrue(r.accepted)
        assertEquals("handoff_completed", r.reason)
        assertEquals(MicOwner.WAKE_SIDECAR, coord.currentOwner)
    }

    // ── (11) desktop crash / open failure → sidecar still recovers ────────────

    @Test
    fun `a desktop open failure hands ownership back to the sidecar`() {
        val sidecar = FakeHandoffSidecar()
        val coord = coordinator(sidecar, openCommandMic = { false }).also { it.markSidecarListening() }

        val r = coord.onWakeEvent(wake(true, "tok1"))

        assertFalse(r.accepted)
        assertEquals("desktop_open_failed", r.reason)
        assertEquals(MicOwner.WAKE_SIDECAR, coord.currentOwner, "not stranded — handed back")
        assertTrue(sidecar.resumeCalls >= 1, "the sidecar was asked to reacquire")
    }

    @Test
    fun `completion relinquishes ownership even if the recorder never verifies closed`() {
        // Simulates a crash/watchdog path where the line didn't fully tear down.
        val coord = coordinator(closeCommandMic = { }, isRecorderActive = { true })
            .also { it.markSidecarListening() }
        coord.onWakeEvent(wake(true, "tok1"))

        coord.onCommandComplete("watchdog_recovery")

        assertEquals(MicOwner.WAKE_SIDECAR, coord.currentOwner, "sidecar is never left unable to recover")
    }

    // ── (12) no state permits simultaneous owners ─────────────────────────────

    @Test
    fun `a second wake while a command is already active is rejected`() {
        val coord = coordinator(isRecorderActive = { true }).also { it.markSidecarListening() }
        assertTrue(coord.onWakeEvent(wake(true, "tok1")).accepted)

        val r = coord.onWakeEvent(wake(true, "tok2")) // command already active
        assertFalse(r.accepted)
        assertTrue(r.reason.startsWith("command_already_active"))
        assertEquals(MicOwner.COMMAND_DESKTOP, coord.currentOwner, "still exactly one owner")
    }

    @Test
    fun `both-open is a protocol violation that stops the desktop line and recovers to one owner`() {
        val closes = AtomicInteger()
        var recorderActive = true
        val sidecar = FakeHandoffSidecar(
            state = AudioStateSnapshot("LISTENING", streamOpen = false, listening = true)
        )
        val coord = coordinator(
            sidecar,
            closeCommandMic = { closes.incrementAndGet(); recorderActive = false },
            isRecorderActive = { recorderActive }
        ).also { it.markSidecarListening() }

        coord.onWakeEvent(wake(true, "tok1"))
        assertEquals(MicOwner.COMMAND_DESKTOP, coord.currentOwner)

        // Now BOTH the sidecar stream and the desktop recorder are open — a protocol violation.
        sidecar.state = AudioStateSnapshot("LISTENING", streamOpen = true, listening = true)
        val ok = coord.checkInvariants()

        assertFalse(ok, "the violation is detected")
        assertEquals(1, closes.get(), "the desktop line is stopped")
        assertEquals(MicOwner.WAKE_SIDECAR, coord.currentOwner, "recovered to a single owner")
    }

    @Test
    fun `sidecar_stream_still_open at wake time is rejected when a release cannot free it`() {
        // The sidecar contradicts its own micReleased flag: audio-state still shows the stream open,
        // and an explicit release doesn't free it (the fake's audio-state stays streamOpen=true) →
        // refuse to fight for the device rather than open a line that will fail LineUnavailable.
        val sidecar = FakeHandoffSidecar(
            state = AudioStateSnapshot("BUSY", streamOpen = true, listening = false)
        )
        val coord = coordinator(sidecar).also { it.markSidecarListening() }

        val r = coord.onWakeEvent(wake(true, "tok1"))
        assertFalse(r.accepted)
        assertEquals("sidecar_stream_still_open", r.reason)
        assertTrue(sidecar.releaseCalls >= 1, "an explicit release was attempted first")
    }
}
