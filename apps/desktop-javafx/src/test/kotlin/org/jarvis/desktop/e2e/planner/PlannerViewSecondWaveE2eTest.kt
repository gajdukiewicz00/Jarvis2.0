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

/**
 * Client-side lens partitioning for the redesigned planner: after a single load,
 * switching the view switcher re-projects the same snapshot with NO further
 * backend traffic. Status-based (date-independent) so it is deterministic under
 * the default system clock.
 */
class PlannerViewSecondWaveE2eTest {

    private fun json(body: String): MockResponse =
        MockResponse().setHeader("Content-Type", "application/json").setBody(body)

    @Suppress("UNCHECKED_CAST")
    private fun items(view: PlannerView): List<TodoTask> =
        (E2eFx.find<ListView<*>>(view)!!.items).toList() as List<TodoTask>

    @Test
    fun `views re-project the snapshot client-side without extra backend calls`() {
        assumeTrue(E2eFx.toolkitAvailable(), "JavaFX toolkit unavailable — skipping")
        val server = MockWebServer()
        server.enqueue(
            json(
                """
                [
                  {"id":1,"title":"Open task","priority":"MEDIUM","status":"TODO"},
                  {"id":2,"title":"Done task","priority":"LOW","status":"DONE"},
                  {"id":3,"title":"Cancelled task","priority":"HIGH","status":"CANCELLED"},
                  {"id":4,"title":"Skipped task","priority":"LOW","status":"SKIPPED"}
                ]
                """.trimIndent()
            )
        )
        server.start()
        try {
            val view = E2eFx.onFx { PlannerView(E2eFx.apiClientFor(server)) }
            E2eFx.onFx { view.onRouteActivated() }
            E2eFx.waitForFx(description = "snapshot loaded") { E2eFx.hasText(view, "Loaded 4 task") }

            E2eFx.onFx { view.selectView(PlannerViewMode.ALL) }
            E2eFx.waitForFx(description = "all lens") { items(view).size == 4 }
            E2eFx.onFx {
                assertEquals(setOf(1L, 2L, 3L, 4L), items(view).map { it.id }.toSet())
            }

            E2eFx.onFx { view.selectView(PlannerViewMode.COMPLETED) }
            E2eFx.waitForFx(description = "completed lens") {
                items(view).map { it.id } == listOf(2L)
            }
            E2eFx.onFx {
                assertTrue(items(view).none { it.id == 3L }, "cancelled task never shows in Completed")
            }

            assertEquals(1, server.requestCount, "lens switches are pure client-side — only the initial load hit the backend")
        } finally {
            server.shutdown()
        }
    }
}
