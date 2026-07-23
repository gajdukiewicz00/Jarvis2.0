package org.jarvis.desktop.e2e.planner

import javafx.scene.control.ComboBox
import javafx.scene.control.ListView
import javafx.scene.control.TextField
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

/**
 * Client-side search + priority filtering for the redesigned planner. After a
 * single load, typing in the search field and choosing a priority narrows the
 * bound list with NO extra backend traffic.
 */
class PlannerViewThirdWaveE2eTest {

    private fun json(body: String): MockResponse =
        MockResponse().setHeader("Content-Type", "application/json").setBody(body)

    @Suppress("UNCHECKED_CAST")
    private fun items(view: PlannerView): List<TodoTask> =
        (E2eFx.find<ListView<*>>(view)!!.items).toList() as List<TodoTask>

    @Test
    fun `search and priority filter narrow the list client-side`() {
        assumeTrue(E2eFx.toolkitAvailable(), "JavaFX toolkit unavailable — skipping")
        val server = MockWebServer()
        server.enqueue(
            json(
                """
                [
                  {"id":1,"title":"Alpha report","priority":"HIGH","status":"TODO"},
                  {"id":2,"title":"Beta groceries","priority":"LOW","status":"TODO"},
                  {"id":3,"title":"Gamma report","priority":"HIGH","status":"TODO"}
                ]
                """.trimIndent()
            )
        )
        server.start()
        try {
            val view = E2eFx.onFx { PlannerView(E2eFx.apiClientFor(server)) }
            E2eFx.onFx { view.onRouteActivated() }
            E2eFx.waitForFx(description = "snapshot loaded") { E2eFx.hasText(view, "Loaded 3 task") }
            E2eFx.onFx { view.selectView(PlannerViewMode.ALL) }
            E2eFx.waitForFx(description = "all lens") { items(view).size == 3 }

            // Search narrows to the two "report" tasks.
            E2eFx.onFx { E2eFx.findAll<TextField>(view).first { it.promptText == "Search tasks" }.text = "report" }
            E2eFx.waitForFx(description = "search narrows") {
                items(view).map { it.id }.toSet() == setOf(1L, 3L)
            }

            // Clear search, then filter by HIGH priority -> same two tasks.
            E2eFx.onFx {
                E2eFx.findAll<TextField>(view).first { it.promptText == "Search tasks" }.text = ""
                @Suppress("UNCHECKED_CAST")
                val priorityFilter = E2eFx.findAll<ComboBox<*>>(view)
                    .first { combo -> combo.items.any { it == "Any priority" } } as ComboBox<String>
                priorityFilter.value = "HIGH"
            }
            E2eFx.waitForFx(description = "priority filter narrows") {
                items(view).map { it.id }.toSet() == setOf(1L, 3L)
            }

            assertTrue(items(view).all { it.priority == "HIGH" })
            assertEquals(1, server.requestCount, "search + filter are pure client-side — only the initial load hit the backend")
        } finally {
            server.shutdown()
        }
    }
}
