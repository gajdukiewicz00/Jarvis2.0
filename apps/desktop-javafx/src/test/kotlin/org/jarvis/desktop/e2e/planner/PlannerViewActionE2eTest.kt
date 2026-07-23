package org.jarvis.desktop.e2e.planner

import javafx.scene.control.Button
import javafx.scene.control.ListView
import javafx.scene.control.TextField
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.jarvis.desktop.e2e.E2eFx
import org.jarvis.desktop.features.planner.PlannerReadModel.TodoTask
import org.jarvis.desktop.features.planner.PlannerView
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import java.util.concurrent.TimeUnit

/**
 * WRITE/ACTION headless-UI E2E for the redesigned planner: the quick-add flow the
 * user fires from the fixed top row, plus its client-side blank-title guard.
 *
 * These construct the view WITHOUT `onRouteActivated()`, so the only backend
 * traffic is the action under test (create + the snapshot reload).
 */
class PlannerViewActionE2eTest {

    private fun json(body: String): MockResponse =
        MockResponse().setHeader("Content-Type", "application/json").setBody(body)

    private fun drain(server: MockWebServer, count: Int): List<RecordedRequest> {
        val out = mutableListOf<RecordedRequest>()
        repeat(count) {
            val req = server.takeRequest(3, TimeUnit.SECONDS) ?: return out
            out += req
        }
        return out
    }

    @Suppress("UNCHECKED_CAST")
    private fun items(view: PlannerView): List<TodoTask> =
        (E2eFx.find<ListView<*>>(view)!!.items).toList() as List<TodoTask>

    private fun selectedId(view: PlannerView): Long? =
        (E2eFx.find<ListView<*>>(view)!!.selectionModel.selectedItem as? TodoTask)?.id

    @Test
    fun `quick capture posts create then reloads and reveals the new task selected`() {
        assumeTrue(E2eFx.toolkitAvailable(), "JavaFX toolkit unavailable — skipping")
        val server = MockWebServer()
        server.enqueue(json("""{"id":501,"title":"Draft release notes","priority":"MEDIUM","status":"TODO"}"""))
        server.enqueue(json("""[{"id":501,"title":"Draft release notes","priority":"MEDIUM","status":"TODO"}]"""))
        server.start()
        try {
            val view = E2eFx.onFx { PlannerView(E2eFx.apiClientFor(server)) }

            E2eFx.onFx {
                E2eFx.findAll<TextField>(view).first { it.promptText == "Add a task title" }.text = "Draft release notes"
                E2eFx.findAll<Button>(view).first { it.text == "Add task" }.fire()
            }

            E2eFx.waitForFx(description = "created task present + selected") {
                val created = items(view).firstOrNull { it.title == "Draft release notes" }
                created != null && selectedId(view) == created.id
            }
            E2eFx.onFx { assertTrue(E2eFx.hasText(view, "Task created"), "success feedback shown") }

            val requests = drain(server, 2)
            assertEquals(2, requests.size)
            assertEquals("POST", requests[0].method)
            assertTrue(requests[0].path!!.endsWith("/api/v1/tools/todo/create"), "path: ${requests[0].path}")
            assertTrue(requests[0].body.readUtf8().contains("Draft release notes"), "title in create body")
            assertTrue(requests[1].path!!.endsWith("/api/v1/tools/todo/list"), "reloaded via todo/list")
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `blank quick-add title is rejected client-side with no backend call`() {
        assumeTrue(E2eFx.toolkitAvailable(), "JavaFX toolkit unavailable — skipping")
        val server = MockWebServer()
        server.start()
        try {
            val view = E2eFx.onFx { PlannerView(E2eFx.apiClientFor(server)) }

            E2eFx.onFx {
                E2eFx.findAll<Button>(view).first { it.text == "Add task" }.fire()
            }

            E2eFx.waitForFx(description = "validation warning shown") {
                E2eFx.hasText(view, "Task title is required")
            }
            E2eFx.onFx { assertTrue(E2eFx.hasText(view, "Input needed"), "warning pill shown") }

            assertEquals(0, server.requestCount, "no backend call for a blank title")
        } finally {
            server.shutdown()
        }
    }
}
