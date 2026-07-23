package org.jarvis.desktop.e2e.planner

import javafx.scene.control.ListView
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.jarvis.desktop.e2e.E2eFx
import org.jarvis.desktop.features.planner.PlannerReadModel.TodoTask
import org.jarvis.desktop.features.planner.PlannerView
import org.jarvis.desktop.features.planner.PlannerViewMode
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import java.util.concurrent.TimeUnit

/**
 * READ/LOAD headless-UI E2E for the redesigned virtualized planner. The view now
 * loads exactly ONE endpoint on activation — POST /api/v1/tools/todo/list — and
 * projects the full task list client-side, so assertions are item-level rather
 * than cell-text (cells are virtualized and unskinned headlessly).
 */
class PlannerViewLoadE2eTest {

    private fun json(body: String): MockResponse =
        MockResponse().setHeader("Content-Type", "application/json").setBody(body)

    @Suppress("UNCHECKED_CAST")
    private fun items(view: PlannerView): List<TodoTask> =
        (E2eFx.find<ListView<*>>(view)!!.items).toList() as List<TodoTask>

    @Test
    fun `route activation loads the snapshot into the virtualized list`() {
        assumeTrue(E2eFx.toolkitAvailable(), "JavaFX toolkit unavailable — skipping")
        val server = MockWebServer()
        server.enqueue(
            json(
                """
                [
                  {"id":101,"title":"Write quarterly report","priority":"HIGH","status":"TODO"},
                  {"id":102,"title":"Buy groceries","priority":"LOW","status":"DONE"}
                ]
                """.trimIndent()
            )
        )
        server.start()
        try {
            val view = E2eFx.onFx { PlannerView(E2eFx.apiClientFor(server)) }
            E2eFx.onFx { view.onRouteActivated() }
            E2eFx.waitForFx(description = "snapshot loaded") { E2eFx.hasText(view, "Loaded 2 task") }

            E2eFx.onFx { view.selectView(PlannerViewMode.ALL) }
            E2eFx.waitForFx(description = "both tasks bound") { items(view).size == 2 }
            E2eFx.onFx {
                assertTrue(items(view).any { it.title == "Write quarterly report" })
                assertTrue(items(view).any { it.title == "Buy groceries" })
                assertTrue(E2eFx.hasText(view, "Ready"), "feedback pill reached Ready")
            }

            val request = server.takeRequest(3, TimeUnit.SECONDS)!!
            assertEquals("POST", request.method)
            assertTrue(request.path!!.endsWith("/api/v1/tools/todo/list"), "path: ${request.path}")
            assertEquals(1, server.requestCount, "load is a single call — no brief/plan-mode fan-out")
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `empty snapshot leaves the list empty`() {
        assumeTrue(E2eFx.toolkitAvailable(), "JavaFX toolkit unavailable — skipping")
        val server = MockWebServer()
        server.enqueue(json("[]"))
        server.start()
        try {
            val view = E2eFx.onFx { PlannerView(E2eFx.apiClientFor(server)) }
            E2eFx.onFx { view.onRouteActivated() }
            E2eFx.waitForFx(description = "empty load finished") { E2eFx.hasText(view, "Loaded 0 task") }
            E2eFx.onFx {
                view.selectView(PlannerViewMode.ALL)
                assertTrue(items(view).isEmpty(), "no tasks bound")
            }

            val request = server.takeRequest(3, TimeUnit.SECONDS)!!
            assertEquals("POST", request.method)
            assertTrue(request.path!!.endsWith("/api/v1/tools/todo/list"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `snapshot HTTP 500 surfaces an error state without crashing`() {
        assumeTrue(E2eFx.toolkitAvailable(), "JavaFX toolkit unavailable — skipping")
        val server = MockWebServer()
        server.enqueue(MockResponse().setResponseCode(500).setBody("""{"error":"boom"}"""))
        server.start()
        try {
            val view = E2eFx.onFx { PlannerView(E2eFx.apiClientFor(server)) }
            E2eFx.onFx { view.onRouteActivated() }
            E2eFx.waitForFx(description = "error surfaced") { E2eFx.hasText(view, "Error") }
            E2eFx.onFx { assertTrue(items(view).isEmpty(), "no tasks bound on a failed load") }

            val request = server.takeRequest(3, TimeUnit.SECONDS)!!
            assertEquals("POST", request.method)
            assertTrue(request.path!!.endsWith("/api/v1/tools/todo/list"))
        } finally {
            server.shutdown()
        }
    }
}
