package org.jarvis.desktop.e2e.diagnostics

import javafx.scene.control.Button
import javafx.scene.control.TitledPane
import javafx.scene.layout.VBox
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.jarvis.desktop.e2e.E2eFx
import org.jarvis.desktop.features.diagnostics.DiagnosticsView
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Verifies the restructured Diagnostics: a PRIMARY readiness band that carries an
 * honest headline + a recommended action for a degraded fixture, and an ADVANCED
 * disclosure (collapsed by default) that is the ONLY place raw technical detail
 * (endpoint targets / HTTP text) appears.
 */
class DiagnosticsReadinessBandE2eTest {

    /** Every endpoint probe answers 503 so the desktop layer resolves to DOWN. */
    private fun degradedDispatcher(): Dispatcher = object : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse =
            MockResponse().setResponseCode(503).setHeader("Content-Type", "application/json").setBody("""{"status":"DOWN"}""")
    }

    private fun buildView(server: MockWebServer): DiagnosticsView =
        E2eFx.onFx { DiagnosticsView(E2eFx.apiClientFor(server)) }

    private fun band(view: DiagnosticsView): VBox =
        E2eFx.findAll<VBox>(view).first { it.styleClass.contains("diagnostics-readiness-band") }

    private fun advancedPane(view: DiagnosticsView): TitledPane =
        E2eFx.findAll<TitledPane>(view).first { it.styleClass.contains("diagnostics-advanced-pane") }

    @Test
    fun `primary band shows a readiness verdict plus a recommended action, raw detail only in advanced`() {
        val server = MockWebServer()
        server.dispatcher = degradedDispatcher()
        server.start()
        val view = buildView(server)
        try {
            E2eFx.onFx { E2eFx.findAll<Button>(view).first { it.text == "Retry" }.fire() }

            // The primary band renders the degraded headline + the gateway action.
            E2eFx.waitForFx(timeoutMs = 45_000, description = "readiness band rendered") {
                E2eFx.hasText(band(view), "Start the API gateway")
            }

            E2eFx.onFx {
                val primary = band(view)
                assertTrue(E2eFx.hasText(primary, "need attention"), "degraded headline in the primary band")
                assertTrue(E2eFx.hasText(primary, "Start the API gateway"), "recommended action in the primary band")
                // No raw endpoint target / technical URL leaks into the primary band.
                assertFalse(E2eFx.hasText(primary, "actuator"), "raw endpoint target must not be in the primary band")

                val advanced = advancedPane(view)
                assertFalse(advanced.isExpanded, "advanced disclosure is collapsed by default")
                // The raw technical detail lives inside the (collapsed) advanced disclosure.
                assertTrue(E2eFx.hasText(advanced, "actuator"), "raw endpoint target lives in the advanced disclosure")
            }
        } finally {
            E2eFx.onFx { view.onShellShutdown() }
            server.shutdown()
        }
    }

    @Test
    fun `advanced disclosure exists and stays collapsed on first render`() {
        val server = MockWebServer()
        server.dispatcher = degradedDispatcher()
        server.start()
        val view = buildView(server)
        try {
            E2eFx.onFx {
                val advanced = advancedPane(view)
                assertNotNull(advanced)
                assertFalse(advanced.isExpanded, "collapsed by default")
                assertTrue(E2eFx.hasText(view, "Advanced details"), "disclosure titled")
                // Section scaffolding the existing suite relies on is preserved inside it.
                assertTrue(E2eFx.hasText(view, "Launcher / Runtime Health"))
                assertTrue(E2eFx.hasText(view, "Desktop / Client Endpoint Probes"))
            }
        } finally {
            E2eFx.onFx { view.onShellShutdown() }
            server.shutdown()
        }
    }
}
