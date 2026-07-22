package org.jarvis.desktop.audio

import org.jarvis.desktop.audio.AudioFormatSupport.OpenFailureClass

/**
 * Phase 6 — BOUNDED OPEN RETRY.
 *
 * After [AudioFormatSupport] has probed a format that truly opens, the *real* capture open can still
 * momentarily fail with a TRANSIENT `DEVICE_BUSY` — the sidecar released the raw ALSA device only
 * milliseconds earlier and the kernel hasn't finished tearing the stream down. This helper retries
 * the real open on TRANSIENT failures ONLY, with a fixed backoff (0/50/100/200/400 ms, ~1–2 s max),
 * and NEVER retries a permanent `FORMAT_UNSUPPORTED` (that would spin forever on a wrong format).
 *
 * Pure and deterministic: the open/classify/sleep/clock are all injected seams, so tests exercise a
 * fake exclusive device (busy N times then free) without any real hardware.
 */
object AudioOpenRetry {

    /** Backoff before each attempt, in ms. Attempt 1 is immediate (0). Sum ≈ 750 ms, ≤ ~2 s total. */
    val BACKOFFS_MS: LongArray = longArrayOf(0, 50, 100, 200, 400)

    /** One open attempt's outcome, for the `command.audio.open.attempt` log line. */
    data class Attempt(
        val attempt: Int,
        val elapsedMs: Long,
        val succeeded: Boolean,
        val failure: OpenFailureClass?
    )

    /** Terminal outcome of the retry loop. */
    data class Outcome(
        val opened: Boolean,
        val attempts: List<Attempt>,
        val lastFailure: OpenFailureClass?
    )

    /**
     * Run the bounded open-with-retry loop.
     *
     * @param open performs one real open attempt; returns normally on success, throws on failure.
     *             On success the caller keeps the line open (this helper does NOT close it).
     * @param classify maps a thrown failure to an [OpenFailureClass] (usually [AudioFormatSupport.classifyOpenFailure]).
     * @param onAttempt receives each [Attempt] for logging (never null; called once per attempt).
     * @param sleep pause between attempts (injected for tests; real = Thread.sleep).
     * @param nowMs monotonic-ish clock for elapsed accounting (injected for tests).
     *
     * Stops early on the first success, or on the first NON-transient failure (which is never worth
     * retrying), or when [BACKOFFS_MS] is exhausted.
     */
    fun openWithRetry(
        open: () -> Unit,
        classify: (Throwable) -> OpenFailureClass = AudioFormatSupport::classifyOpenFailure,
        onAttempt: (Attempt) -> Unit = {},
        sleep: (Long) -> Unit = { Thread.sleep(it) },
        nowMs: () -> Long = { System.currentTimeMillis() }
    ): Outcome {
        val started = nowMs()
        val attempts = ArrayList<Attempt>(BACKOFFS_MS.size)
        var lastFailure: OpenFailureClass? = null

        for ((index, backoff) in BACKOFFS_MS.withIndex()) {
            if (backoff > 0) sleep(backoff)
            val failure = try {
                open()
                null
            } catch (t: Throwable) {
                classify(t)
            }
            val attempt = Attempt(
                attempt = index + 1,
                elapsedMs = nowMs() - started,
                succeeded = failure == null,
                failure = failure
            )
            attempts.add(attempt)
            onAttempt(attempt)

            if (failure == null) {
                return Outcome(opened = true, attempts = attempts, lastFailure = null)
            }
            lastFailure = failure
            // Only DEVICE_BUSY is transient; a permanent failure (FORMAT_UNSUPPORTED, PERMISSION,
            // DISCONNECTED, PROVIDER, UNKNOWN) is returned immediately — never spun on.
            if (!AudioFormatSupport.isTransient(failure)) {
                return Outcome(opened = false, attempts = attempts, lastFailure = failure)
            }
        }
        return Outcome(opened = false, attempts = attempts, lastFailure = lastFailure)
    }
}
