package org.jarvis.desktop.audio

import org.jarvis.desktop.audio.AudioFormatSupport.OpenFailureClass
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import javax.sound.sampled.LineUnavailableException

/**
 * Phase 6 — bounded open retry. Drives [AudioOpenRetry.openWithRetry] with a FAKE exclusive device
 * (busy N times, then free) so the retry/backoff policy is verified without any real hardware.
 */
class AudioOpenRetryTest {

    private fun busy(): Nothing = throw LineUnavailableException("resource temporarily unavailable")
    private fun formatUnsupported(): Nothing =
        throw IllegalArgumentException("line with format PCM_SIGNED 48000.0 Hz mono not supported")

    @Test
    fun `transient DEVICE_BUSY retries with backoff then succeeds`() {
        var attempts = 0
        val sleeps = mutableListOf<Long>()
        var clock = 0L

        // Busy for the first two attempts, opens on the third.
        val outcome = AudioOpenRetry.openWithRetry(
            open = { attempts++; if (attempts < 3) busy() },
            sleep = { sleeps.add(it); clock += it },
            nowMs = { clock }
        )

        assertTrue(outcome.opened, "opens once the device frees up")
        assertEquals(3, outcome.attempts.size, "exactly three attempts")
        assertEquals(listOf(50L, 100L), sleeps, "backoff before attempts 2 and 3 (attempt 1 is immediate)")
        assertTrue(outcome.attempts.last().succeeded)
    }

    @Test
    fun `permanent FORMAT_UNSUPPORTED does not retry`() {
        var attempts = 0
        val sleeps = mutableListOf<Long>()

        val outcome = AudioOpenRetry.openWithRetry(
            open = { attempts++; formatUnsupported() },
            sleep = { sleeps.add(it) }
        )

        assertFalse(outcome.opened)
        assertEquals(1, attempts, "a permanent format failure is never retried")
        assertEquals(1, outcome.attempts.size)
        assertTrue(sleeps.isEmpty(), "no backoff sleeps for a non-transient failure")
        assertEquals(OpenFailureClass.FORMAT_UNSUPPORTED, outcome.lastFailure)
    }

    @Test
    fun `a device that stays busy exhausts the bounded backoff and gives up`() {
        val sleeps = mutableListOf<Long>()
        var clock = 0L

        val outcome = AudioOpenRetry.openWithRetry(
            open = { busy() },
            sleep = { sleeps.add(it); clock += it },
            nowMs = { clock }
        )

        assertFalse(outcome.opened)
        assertEquals(AudioOpenRetry.BACKOFFS_MS.size, outcome.attempts.size, "one attempt per backoff slot")
        assertEquals(listOf(50L, 100L, 200L, 400L), sleeps, "the full bounded schedule, then stop")
        assertEquals(OpenFailureClass.DEVICE_BUSY, outcome.lastFailure)
        assertTrue(clock <= 2_000L, "total elapsed stays within the ~1-2s ceiling")
    }

    @Test
    fun `first attempt is immediate with no sleep`() {
        val sleeps = mutableListOf<Long>()
        val outcome = AudioOpenRetry.openWithRetry(open = { /* success */ }, sleep = { sleeps.add(it) })

        assertTrue(outcome.opened)
        assertEquals(1, outcome.attempts.size)
        assertTrue(sleeps.isEmpty(), "an immediately-openable device never sleeps")
    }

    @Test
    fun `each attempt is reported for logging`() {
        val reported = mutableListOf<AudioOpenRetry.Attempt>()
        var attempts = 0

        AudioOpenRetry.openWithRetry(
            open = { attempts++; if (attempts < 2) busy() },
            onAttempt = { reported.add(it) },
            sleep = { }
        )

        assertEquals(2, reported.size)
        assertEquals(1, reported[0].attempt)
        assertFalse(reported[0].succeeded)
        assertEquals(OpenFailureClass.DEVICE_BUSY, reported[0].failure)
        assertTrue(reported[1].succeeded)
    }
}
