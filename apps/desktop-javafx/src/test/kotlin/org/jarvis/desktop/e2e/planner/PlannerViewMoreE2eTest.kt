package org.jarvis.desktop.e2e.planner

import javafx.scene.control.Button
import javafx.scene.control.ListView
import javafx.scene.control.TextField
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.jarvis.desktop.e2e.E2eFx
import org.jarvis.desktop.features.planner.PlannerFilter
import org.jarvis.desktop.features.planner.PlannerReadModel.TodoTask
import org.jarvis.desktop.features.planner.PlannerView
import org.jarvis.desktop.features.planner.PlannerViewMode
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import java.util.concurrent.TimeUnit

/**
 * ACTION/edge headless-UI E2E for the redesigned planner: completing a task moves
 * it into the Completed lens, and a failed create surfaces an honest error.
 *
 * Completion is driven through the keyboard/context-menu entry point
 * [PlannerView.completeSelected] after selecting a row (cell buttons are
 * virtualized and unreachable headlessly), which is exactly what the SPACE key and
 * the row context menu invoke.
 */
class PlannerViewMoreE2eTest {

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
    private fun listView(view: PlannerView): ListView<TodoTask> =
        E2eFx.find<ListView<*>>(view)!! as ListView<TodoTask>

    private fun items(view: PlannerView): List<TodoTask> = listView(view).items.toList()

    @Test
    fun `completing a task posts to todo complete and moves it into the Completed lens`() {
        assumeTrue(E2eFx.toolkitAvailable(), "JavaFX toolkit unavailable — skipping")
        val server = MockWebServer()
        server.enqueue(json("""[{"id":401,"title":"Pay rent","priority":"HIGH","status":"TODO"}]"""))
        server.enqueue(json("""{"id":401,"title":"Pay rent","priority":"HIGH","status":"DONE"}"""))
        server.enqueue(json("""[{"id":401,"title":"Pay rent","priority":"HIGH","status":"DONE"}]"""))
        server.start()
        try {
            val view = E2eFx.onFx { PlannerView(E2eFx.apiClientFor(server)) }
            E2eFx.onFx { view.onRouteActivated() }
            E2eFx.waitForFx(description = "task loaded") { E2eFx.hasText(view, "Loaded 1 task") }

            E2eFx.onFx { view.selectView(PlannerViewMode.ALL) }
            E2eFx.waitForFx(description = "task bound") { items(view).size == 1 }
            E2eFx.onFx {
                val open = items(view).first { PlannerFilter.isOpen(it) }
                listView(view).selectionModel.select(open)
                view.completeSelected()
            }

            E2eFx.waitForFx(description = "completion feedback") { E2eFx.hasText(view, "Task completed") }
            E2eFx.onFx { view.selectView(PlannerViewMode.COMPLETED) }
            E2eFx.waitForFx(description = "task now in Completed lens") {
                items(view).any { it.id == 401L && it.status == "DONE" }
            }

            val requests = drain(server, 3)
            assertEquals(3, requests.size)
            assertTrue(requests[0].path!!.endsWith("/api/v1/tools/todo/list"), "initial load")
            assertEquals("POST", requests[1].method)
            assertTrue(requests[1].path!!.endsWith("/api/v1/tools/todo/complete"), "path: ${requests[1].path}")
            assertTrue(requests[2].path!!.endsWith("/api/v1/tools/todo/list"), "reload after complete")
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `quick capture surfaces an error when create fails on the backend`() {
        assumeTrue(E2eFx.toolkitAvailable(), "JavaFX toolkit unavailable — skipping")
        val server = MockWebServer()
        server.enqueue(MockResponse().setResponseCode(500).setBody("""{"error":"nope"}"""))
        server.start()
        try {
            val view = E2eFx.onFx { PlannerView(E2eFx.apiClientFor(server)) }

            E2eFx.onFx {
                E2eFx.findAll<TextField>(view).first { it.promptText == "Add a task title" }.text = "Doomed task"
                E2eFx.findAll<Button>(view).first { it.text == "Add task" }.fire()
            }

            E2eFx.waitForFx(description = "error feedback after create fails") { E2eFx.hasText(view, "Error") }

            val request = server.takeRequest(3, TimeUnit.SECONDS)!!
            assertEquals("POST", request.method)
            assertTrue(request.path!!.endsWith("/api/v1/tools/todo/create"), "path: ${request.path}")
        } finally {
            server.shutdown()
        }
    }
}
