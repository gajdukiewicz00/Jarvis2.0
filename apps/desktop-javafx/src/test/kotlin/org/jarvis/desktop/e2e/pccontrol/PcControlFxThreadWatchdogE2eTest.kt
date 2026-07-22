package org.jarvis.desktop.e2e.pccontrol

import javafx.scene.Node
import javafx.scene.control.Button
import javafx.scene.control.ScrollPane
import javafx.scene.control.TextField
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.jarvis.desktop.e2e.E2eFx
import org.jarvis.desktop.features.pccontrol.PcControlView
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * JavaFX-thread watchdog for the PC-control action path (WAVE 0.1).
 *
 * Before the fix, "Send to Orchestrator" ran the blocking [org.jarvis.desktop.api.ApiClient.post]
 * HTTP round-trip (up to 10 s connect + 10 s read) *directly on the JavaFX
 * Application Thread*, freezing the whole UI. These tests prove the opposite:
 *
 *  1. While a deliberately-stalled backend holds the request in flight, the FX
 *     thread stays responsive — `Platform.runLater` round-trips keep completing
 *     well inside a small budget (they would block for the entire stall if the
 *     handler ran on the FX thread).
 *  2. Navigating away ([PcControlView.onRouteDeactivated]) and shell teardown
 *     ([PcControlView.onShellShutdown]) discard the pending result: when the
 *     backend finally answers, the (now-stale) success never touches the scene
 *     graph of the departed view.
 *
 * The backend is a [MockWebServer] whose dispatcher blocks on a test-controlled
 * latch, so the request is genuinely in flight without any real network or
 * arbitrary sleeps.
 */
class PcControlFxThreadWatchdogE2eTest {

    private val sendButtonLabel = "Send to Orchestrator"
    private val commandText = "increase volume"

    private fun contentRoot(view: PcControlView): Node =
        E2eFx.find<ScrollPane>(view)?.content ?: view

    private fun sendButton(view: PcControlView): Button =
        E2eFx.findAll<Button>(contentRoot(view)).first { it.text == sendButtonLabel }

    private fun commandField(view: PcControlView): TextField =
        requireNotNull(E2eFx.find<TextField>(contentRoot(view))) { "PC Control text-command field not found" }

    /** A MockWebServer whose response is withheld until [release] is counted down. */
    private class StalledBackend(
        val requestArrived: CountDownLatch = CountDownLatch(1),
        val release: CountDownLatch = CountDownLatch(1)
    ) : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse {
            requestArrived.countDown()
            // Hold the request in flight (worker thread blocks here), then answer.
            release.await(10, TimeUnit.SECONDS)
            return MockResponse()
                .setHeader("Content-Type", "application/json")
                .setBody("""{"status":"accepted"}""")
        }
    }

    @Test
    fun `send action does not block the FX thread while the backend stalls`() {
        val server = MockWebServer()
        val backend = StalledBackend()
        server.dispatcher = backend
        server.start()
        try {
            val view = E2eFx.onFx { PcControlView(E2eFx.apiClientFor(server)) }

            // Fire the real control. The handler must return immediately (work is
            // handed to the background executor), so this onFx round-trip is fast.
            E2eFx.onFx {
                commandField(view).text = commandText
                sendButton(view).fire()
            }

            // The worker thread is now blocked inside the HTTP call.
            assertTrue(
                backend.requestArrived.await(5, TimeUnit.SECONDS),
                "background worker never reached the backend"
            )

            // Loading state is shown on the affected control only.
            E2eFx.onFx {
                assertTrue(sendButton(view).isDisable, "send button should show a loading (disabled) state")
            }

            // WATCHDOG: with the backend stalled, the FX thread must keep servicing
            // work. If the handler had run on the FX thread, each round-trip would
            // block for the full stall and blow the budget.
            repeat(FX_ROUND_TRIPS) {
                val startNs = System.nanoTime()
                E2eFx.onFx { E2eFx.visibleText(contentRoot(view)) }
                val elapsedMs = (System.nanoTime() - startNs) / 1_000_000
                assertTrue(
                    elapsedMs < FX_RESPONSIVE_BUDGET_MS,
                    "FX thread appears blocked: runLater round-trip took ${elapsedMs}ms " +
                        "(budget ${FX_RESPONSIVE_BUDGET_MS}ms) while the backend was stalled"
                )
                Thread.sleep(POLL_GAP_MS)
            }

            // The action is still genuinely in flight (backend not released yet).
            E2eFx.onFx {
                assertFalse(E2eFx.hasText(contentRoot(view), "Command sent"), "must not resolve before the backend answers")
            }

            // Navigate away: the pending result must now be discarded.
            E2eFx.onFx { view.onRouteDeactivated() }

            // Let the stalled backend answer — the success is stale and must be ignored.
            backend.release.countDown()

            val deadline = System.nanoTime() + STALE_OBSERVE_MS * 1_000_000L
            while (System.nanoTime() < deadline) {
                E2eFx.onFx {
                    assertFalse(
                        E2eFx.hasText(contentRoot(view), "Command sent"),
                        "a result that arrived after navigating away must not update the view"
                    )
                }
                Thread.sleep(POLL_GAP_MS)
            }

            // The field is never cleared, because the stale success was dropped.
            E2eFx.onFx {
                assertEquals(commandText, commandField(view).text, "field must be preserved when the result is discarded")
            }
        } finally {
            backend.release.countDown()
            server.shutdown()
        }
    }

    @Test
    fun `shell shutdown while in flight discards the result and stops accepting work`() {
        val server = MockWebServer()
        val backend = StalledBackend()
        server.dispatcher = backend
        server.start()
        try {
            val view = E2eFx.onFx { PcControlView(E2eFx.apiClientFor(server)) }

            E2eFx.onFx {
                commandField(view).text = commandText
                sendButton(view).fire()
            }
            assertTrue(backend.requestArrived.await(5, TimeUnit.SECONDS), "worker never reached the backend")

            // Tear the view down while the request is in flight.
            E2eFx.onFx { view.onShellShutdown() }

            // Further actions are short-circuited: firing again must not open a new request.
            E2eFx.onFx {
                commandField(view).text = "second attempt"
                sendButton(view).fire()
            }

            backend.release.countDown()

            val deadline = System.nanoTime() + STALE_OBSERVE_MS * 1_000_000L
            while (System.nanoTime() < deadline) {
                E2eFx.onFx {
                    assertFalse(
                        E2eFx.hasText(contentRoot(view), "Command sent"),
                        "a result arriving after disposal must not update the view"
                    )
                }
                Thread.sleep(POLL_GAP_MS)
            }

            assertEquals(1, server.requestCount, "disposed tab must not submit further backend work")
        } finally {
            backend.release.countDown()
            server.shutdown()
        }
    }

    private companion object {
        private const val FX_ROUND_TRIPS = 5
        private const val FX_RESPONSIVE_BUDGET_MS = 2_000L
        private const val POLL_GAP_MS = 50L
        private const val STALE_OBSERVE_MS = 1_200L
    }
}
