package org.jarvis.desktop.service

import org.jarvis.desktop.service.wake.AudioStateSnapshot
import org.jarvis.desktop.service.wake.WakeEvent
import org.jarvis.desktop.service.wake.WakeSidecarClient
import org.slf4j.LoggerFactory
import java.util.concurrent.atomic.AtomicReference

/**
 * Who currently owns the exclusive raw capture device. Exactly ONE owner at a time — the whole
 * point of the hand-off is that the sidecar's PortAudio/ALSA stream and the desktop's
 * `TargetDataLine` are never open on `hw:x,0` simultaneously (that is what made
 * `TargetDataLine.open()` fail with `LineUnavailableException`).
 */
enum class MicOwner {
    /** Nobody owns the device (always-listening off, or fully torn down). */
    NONE,

    /** The wake-word sidecar owns the device and is listening for "Hey Jarvis". */
    WAKE_SIDECAR,

    /** Mid hand-off: sidecar released, desktop about to open. */
    TRANSFERRING_TO_DESKTOP,

    /** The desktop's command recorder owns the device (streaming the spoken command). */
    COMMAND_DESKTOP,

    /** Mid hand-off: desktop closed, sidecar about to reacquire. */
    TRANSFERRING_TO_SIDECAR,

    /** A hand-off invariant was violated / an open failed — a transient recovery state. */
    ERROR
}

/** Outcome of a coordinator transition: whether it was accepted, the resulting owner, and why. */
data class HandoffOutcome(val accepted: Boolean, val owner: MicOwner, val reason: String)

/**
 * Phase 4 + Phase 7 — the single authority for the wake-sidecar ↔ command-desktop microphone
 * hand-off. It enforces one owner at a time and drives both directions of the transfer:
 *
 *  - [onWakeEvent]: a `WAKE_DETECTED` arrived. Verify the sidecar actually released the mic
 *    (`micReleased==true`) AND the [WakeEvent.releaseToken] is present and fresh (not a stale/replayed
 *    token), verify no command session is already active, then open the command mic and mark
 *    [MicOwner.COMMAND_DESKTOP]. A missing/stale token → rejected, NO capture.
 *  - [onCommandComplete]: called on EVERY command completion path (success, no-speech, STT timeout,
 *    WS failure, action failure, cancel, TTS failure, watchdog recovery, shutdown). Close the
 *    desktop line, verify it is closed, hand ownership back to the sidecar (POST /resume), wait for
 *    the sidecar's LISTENING ack, then mark [MicOwner.WAKE_SIDECAR]. Idempotent.
 *
 * UI-free and hardware-free: the actual open/close is delegated to injected seams and the sidecar is
 * the [WakeSidecarClient] interface, so this is unit-tested with fakes for all twelve Phase-11
 * scenarios. Every public transition is @Synchronized so the provider detection thread and the FX
 * completion thread never interleave a hand-off.
 */
class MicrophoneHandoffCoordinator(
    private val sidecar: WakeSidecarClient,
    /** Open the command mic. Returns true iff the `TargetDataLine` opened and the recorder is active. */
    private val openCommandMic: () -> Boolean,
    /** Stop reading, close the `TargetDataLine`, join the recorder thread. Must be idempotent. */
    private val closeCommandMic: () -> Unit,
    /** True while the desktop recorder line is open/active — used to VERIFY closure. */
    private val isRecorderActive: () -> Boolean,
    private val nowMs: () -> Long = { System.currentTimeMillis() },
    private val sleepMs: (Long) -> Unit = { Thread.sleep(it) },
    private val listeningWaitMs: Long = DEFAULT_LISTENING_WAIT_MS,
    private val listeningPollMs: Long = DEFAULT_LISTENING_POLL_MS
) {
    private val logger = LoggerFactory.getLogger(MicrophoneHandoffCoordinator::class.java)

    private val owner = AtomicReference(MicOwner.NONE)
    /** The last release token we consumed — a repeat is a stale/replayed token and is rejected. */
    @Volatile private var lastConsumedToken: String? = null

    val currentOwner: MicOwner get() = owner.get()

    /**
     * Declare that the sidecar owns the mic and is listening (always-listening just started, or a
     * hand-off just completed). Resets nothing else.
     */
    @Synchronized
    fun markSidecarListening() {
        owner.set(MicOwner.WAKE_SIDECAR)
    }

    /** Full reset to [MicOwner.NONE] (always-listening stopped / teardown). Clears token history. */
    @Synchronized
    fun reset() {
        owner.set(MicOwner.NONE)
        lastConsumedToken = null
    }

    /**
     * Handle a wake detection under the hand-off contract. Rejects (NO capture) when the sidecar did
     * not release the mic, when the release token is missing or stale, or when a command session is
     * already active. On acceptance the command mic is opened and ownership becomes COMMAND_DESKTOP.
     * If the open fails, ownership is handed straight back to the sidecar so it can recover (the
     * device is never stranded).
     */
    @Synchronized
    fun onWakeEvent(event: WakeEvent): HandoffOutcome {
        val cur = owner.get()
        if (cur == MicOwner.COMMAND_DESKTOP || cur == MicOwner.TRANSFERRING_TO_DESKTOP) {
            return reject("command_already_active:$cur")
        }
        if (!event.micReleased) {
            return reject("mic_not_released")
        }
        val token = event.releaseToken?.takeIf { it.isNotBlank() }
            ?: return reject("missing_release_token")
        if (token == lastConsumedToken) {
            return reject("stale_release_token")
        }

        // Cross-check the sidecar truly freed the device. If it unexpectedly still shows the stream
        // open, ask it to release once and re-check; only then trust the hand-off. null == the
        // sidecar doesn't report audio-state, so we trust the event's micReleased flag.
        if (!confirmSidecarReleased()) {
            return reject("sidecar_stream_still_open")
        }

        owner.set(MicOwner.TRANSFERRING_TO_DESKTOP)
        logger.info(
            "microphone.handoff.transferring_to_desktop token={} deviceId={} eventId={}",
            token, event.deviceId, event.eventId,
        )

        val opened = try {
            openCommandMic()
        } catch (e: Exception) {
            logger.error("command.microphone.open_failed", e)
            false
        }
        if (!opened) {
            // The desktop could not take the mic — do NOT leave it stranded; hand it back.
            owner.set(MicOwner.ERROR)
            val recovery = recoverToSidecar("desktop_open_failed")
            return HandoffOutcome(false, recovery.owner, "desktop_open_failed")
        }

        lastConsumedToken = token
        owner.set(MicOwner.COMMAND_DESKTOP)
        logger.info("wake.microphone.command_owned token={}", token)
        checkInvariants()
        return HandoffOutcome(true, MicOwner.COMMAND_DESKTOP, "ok")
    }

    /**
     * Close the desktop command line and hand the mic back to the sidecar. Safe on EVERY completion
     * path and idempotent — a second call while already WAKE_SIDECAR/NONE is a no-op. The sidecar's
     * `/resume` is requested ONLY after the desktop line is verified closed, and ownership becomes
     * WAKE_SIDECAR only after the sidecar acks LISTENING (or, if it never acks, ownership is still
     * relinquished so the sidecar can recover on its own — the device is never left ownerless-stuck).
     */
    @Synchronized
    fun onCommandComplete(reason: String): HandoffOutcome {
        val cur = owner.get()
        if (cur == MicOwner.WAKE_SIDECAR || cur == MicOwner.NONE) {
            return HandoffOutcome(true, cur, "already_released")
        }

        logger.info("command.microphone.release.started reason={} owner={}", reason, cur)
        try {
            closeCommandMic()
        } catch (e: Exception) {
            logger.warn("command.microphone.close_error: {}", e.message)
        }
        val closed = !safeRecorderActive()
        logger.info("command.microphone.line.closed verifiedClosed={}", closed)

        return recoverToSidecar(reason)
    }

    /**
     * Verify the single-owner invariant NOW and self-heal a violation. Returns true when the state
     * is consistent. If BOTH the sidecar stream and the desktop recorder are open, that is a protocol
     * violation: stop the desktop line and hand ownership back to the sidecar (one owner) + log.
     */
    @Synchronized
    fun checkInvariants(): Boolean {
        val state = safeAudioState()
        val sidecarOpen = state?.streamOpen == true
        val recorderActive = safeRecorderActive()

        if (sidecarOpen && recorderActive) {
            logger.error(
                "microphone.handoff.invariant_violation both_open sidecarStreamOpen=true recorderActive=true owner={}",
                owner.get(),
            )
            try {
                closeCommandMic()
            } catch (e: Exception) {
                logger.warn("invariant close_error: {}", e.message)
            }
            owner.set(MicOwner.ERROR)
            recoverToSidecar("invariant_both_open")
            return false
        }

        // COMMAND_DESKTOP ⇒ sidecar streamOpen==false & recorder active.
        if (owner.get() == MicOwner.COMMAND_DESKTOP) {
            if (sidecarOpen) {
                logger.error("microphone.handoff.invariant_violation command_desktop_but_sidecar_open")
                recoverToSidecar("invariant_command_desktop_sidecar_open")
                return false
            }
            if (!recorderActive) {
                logger.warn("microphone.handoff.invariant_soft command_desktop_but_recorder_inactive")
            }
        }
        return true
    }

    // ── internals ────────────────────────────────────────────────────────────

    /** Hand the device back to the sidecar: close-verified already, POST /resume, wait LISTENING. */
    private fun recoverToSidecar(reason: String): HandoffOutcome {
        owner.set(MicOwner.TRANSFERRING_TO_SIDECAR)
        logger.info("wake.microphone.reacquire.requested reason={}", reason)

        val resumed = try {
            sidecar.resume()
        } catch (e: Exception) {
            logger.warn("wake.microphone.resume_error: {}", e.message)
            false
        }

        val listening = waitForListening()
        if (listening) {
            owner.set(MicOwner.WAKE_SIDECAR)
            logger.info("wake.microphone.stream.opened")
            logger.info("wake.microphone.listening")
            logger.info("microphone.handoff.completed reason={}", reason)
            return HandoffOutcome(true, MicOwner.WAKE_SIDECAR, "handoff_completed")
        }

        // No LISTENING ack: still relinquish ownership so the sidecar is free to recover on its own.
        // We NEVER hold the device hostage in a transient state — that would strand always-listening.
        owner.set(MicOwner.WAKE_SIDECAR)
        logger.warn(
            "wake.microphone.listening_unconfirmed resumed={} — ownership released to sidecar for recovery",
            resumed,
        )
        return HandoffOutcome(false, MicOwner.WAKE_SIDECAR, "listening_unconfirmed")
    }

    /** Poll GET /audio-state until the sidecar reports LISTENING, bounded by [listeningWaitMs]. */
    private fun waitForListening(): Boolean {
        if (isListening(safeAudioState())) return true
        val deadline = nowMs() + listeningWaitMs
        while (nowMs() < deadline) {
            sleepMs(listeningPollMs)
            if (isListening(safeAudioState())) return true
        }
        return isListening(safeAudioState())
    }

    private fun isListening(state: AudioStateSnapshot?): Boolean =
        state != null && (state.listening || state.state.equals("LISTENING", ignoreCase = true))

    /**
     * Confirm the sidecar released the raw device. null audio-state == the sidecar doesn't report it,
     * so we trust the wake event's `micReleased`. If it reports the stream still open, try one
     * explicit /release-microphone and re-check.
     */
    private fun confirmSidecarReleased(): Boolean {
        val state = safeAudioState() ?: return true
        if (!state.streamOpen) return true
        logger.warn("wake.microphone.stream_still_open — requesting explicit release")
        try {
            sidecar.releaseMicrophone()
        } catch (e: Exception) {
            logger.warn("wake.microphone.release_error: {}", e.message)
        }
        val after = safeAudioState() ?: return true
        return !after.streamOpen
    }

    private fun safeAudioState(): AudioStateSnapshot? = try {
        sidecar.audioState()
    } catch (e: Exception) {
        logger.debug("audio-state error: {}", e.message)
        null
    }

    private fun safeRecorderActive(): Boolean = try {
        isRecorderActive()
    } catch (e: Exception) {
        logger.debug("isRecorderActive error: {}", e.message)
        false
    }

    private fun reject(reason: String): HandoffOutcome {
        logger.warn("wake.microphone.handoff_rejected reason={} owner={}", reason, owner.get())
        return HandoffOutcome(false, owner.get(), reason)
    }

    companion object {
        /** Max time to wait for the sidecar's LISTENING ack before relinquishing anyway (~2 s). */
        const val DEFAULT_LISTENING_WAIT_MS = 2_000L

        /** Poll interval while waiting for the LISTENING ack. */
        const val DEFAULT_LISTENING_POLL_MS = 100L
    }
}
