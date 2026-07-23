package org.jarvis.desktop.features.planner

import javafx.collections.FXCollections
import javafx.scene.control.ListView
import org.jarvis.desktop.api.ApiClient
import org.jarvis.desktop.config.ConfigSource
import org.jarvis.desktop.config.ResolvedDesktopConfig
import org.jarvis.desktop.e2e.E2eFx
import org.jarvis.desktop.features.planner.PlannerReadModel.Snapshot
import org.jarvis.desktop.features.planner.PlannerReadModel.TodoTask
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import java.time.Clock
import java.util.Locale
import java.util.concurrent.atomic.AtomicReference

/**
 * Data-pipeline performance evidence for the redesigned planner. Headless tests
 * cannot see virtualized cells, so this measures the pieces that DO run on the
 * critical path — filtering each view, a search, binding the observable list and
 * a pure "complete" model op — over 1,000 tasks, and fails if any regresses past
 * a sane budget. It also proves the blocking snapshot load happens OFF the FX
 * thread (a slow fake read model would freeze the UI if it were called on it).
 */
class PlannerLargeDataPerfTest {

    private val today = PlannerFixtures.REFERENCE_DATE
    private val zone = PlannerFixtures.REFERENCE_ZONE

    @Test
    fun `filtering binding and completing 1000 tasks stay under budget`() {
        val tasks = PlannerFixtures.tasks(1000, longRu = true)
        assertEquals(1000, tasks.size)

        // Warm up the JIT so the first-touch class-load cost is not charged to a measurement.
        repeat(5) { PlannerFilter.apply(tasks, PlannerViewMode.ALL, "", null, null, today, zone) }

        val timings = LinkedHashMap<String, Long>()

        PlannerViewMode.values().forEach { mode ->
            val (result, ms) = timed { PlannerFilter.apply(tasks, mode, "", null, null, today, zone) }
            timings["filter:${mode.name}"] = ms
            assertTrue(result.size <= tasks.size)
            assertTrue(ms < BUDGET_MS, "filter ${mode.name} took ${ms}ms (budget ${BUDGET_MS}ms)")
        }

        val (searchResult, searchMs) = timed {
            PlannerFilter.apply(tasks, PlannerViewMode.ALL, "отчёт", null, null, today, zone)
        }
        timings["search"] = searchMs
        assertTrue(searchResult.isNotEmpty(), "long RU search should still match")
        assertTrue(searchMs < BUDGET_MS, "search took ${searchMs}ms (budget ${BUDGET_MS}ms)")

        val (_, priorityMs) = timed { PlannerFilter.apply(tasks, PlannerViewMode.ALL, "", "HIGH", null, today, zone) }
        timings["priorityFilter"] = priorityMs
        assertTrue(priorityMs < BUDGET_MS)

        val filtered = PlannerFilter.apply(tasks, PlannerViewMode.ALL, "", null, null, today, zone)
        val boundList = FXCollections.observableArrayList<TodoTask>()
        val (_, bindMs) = timed { boundList.setAll(filtered) }
        timings["bind"] = bindMs
        assertEquals(1000, boundList.size, "all 1,000 tasks bound to the observable list backing the ListView")
        assertTrue(bindMs < BUDGET_MS, "items.setAll took ${bindMs}ms (budget ${BUDGET_MS}ms)")

        val (_, completeMs) = timed {
            val target = filtered.first { PlannerFilter.isOpen(it) }
            filtered.map { if (it.id == target.id) it.copy(status = "DONE") else it }
        }
        timings["complete"] = completeMs
        assertTrue(completeMs < BUDGET_MS)

        println("[PlannerLargeDataPerfTest] " + timings.entries.joinToString { "${it.key}=${it.value}ms" })
    }

    @Test
    fun `route activation loads the blocking read model off the FX thread`() {
        assumeTrue(E2eFx.toolkitAvailable(), "JavaFX toolkit unavailable — skipping off-thread proof")
        val recordedThread = AtomicReference<String>()
        val service = RecordingService(PlannerFixtures.tasks(1000), recordedThread)
        val clock = Clock.fixed(PlannerFixtures.REFERENCE_INSTANT, PlannerFixtures.REFERENCE_ZONE)

        val view = E2eFx.onFx { PlannerView(deadApiClient(), readModel = service, clock = clock) }

        // Dispatching the load must return to the FX thread immediately, even though the
        // fake snapshot load sleeps for 300ms; if it ran on the FX thread this would block.
        val startNs = System.nanoTime()
        E2eFx.onFx { view.onRouteActivated() }
        val dispatchMs = (System.nanoTime() - startNs) / 1_000_000
        assertTrue(dispatchMs < 250, "onRouteActivated blocked the FX thread for ${dispatchMs}ms")

        // Wait for the blocking load to actually run (it records its thread). We do NOT assert on
        // ListView.items here: the default view (Today) filters the 1000 fixtures, so the visible
        // count is a subset — full 1000-item binding + virtualization is proven in
        // PlannerViewLargeDataE2eTest's ALL view. This test's job is the off-thread guarantee.
        E2eFx.waitForFx(description = "off-thread snapshot load completed") {
            recordedThread.get() != null
        }
        assertNotEquals(
            "JavaFX Application Thread",
            recordedThread.get(),
            "the blocking snapshot load must run on the planner worker, not the FX thread",
        )
    }

    private fun <T> timed(block: () -> T): Pair<T, Long> {
        val start = System.nanoTime()
        val result = block()
        return result to (System.nanoTime() - start) / 1_000_000
    }

    private fun deadApiClient(): ApiClient = ApiClient(
        configProvider = {
            ResolvedDesktopConfig(
                apiGatewayBaseUrl = "http://127.0.0.1:1",
                apiBaseUrl = "http://127.0.0.1:1/api/v1",
                voiceWebSocketUrl = "ws://127.0.0.1:1/ws/voice",
                pcControlWebSocketUrl = "ws://127.0.0.1:1/ws/pc-control",
                locale = Locale.ENGLISH,
                voiceLanguage = "en-US",
                apiGatewaySource = ConfigSource.MANUAL_PERSISTED_SETTINGS,
                apiGatewayReason = "perf test",
                usesManualEndpointOverride = true,
            )
        },
    )

    private class RecordingService(
        private val tasks: List<TodoTask>,
        private val recordedThread: AtomicReference<String>,
    ) : PlannerTaskService {
        override fun loadSnapshot(): Snapshot {
            recordedThread.set(Thread.currentThread().name)
            Thread.sleep(300)
            return Snapshot(tasks)
        }

        override fun createTodo(title: String, description: String?, priority: String, dueDate: java.time.Instant?) =
            error("not used")

        override fun updateTodo(
            id: Long,
            title: String,
            description: String?,
            priority: String,
            dueDate: java.time.Instant?,
        ) = error("not used")

        override fun deleteTodo(id: Long) = error("not used")
        override fun completeTodo(id: Long) = error("not used")
        override fun skipOccurrence(id: Long) = error("not used")
        override fun completeOccurrence(id: Long) = error("not used")
        override fun generateNextOccurrences(id: Long, count: Int) = error("not used")
    }

    private companion object {
        private const val BUDGET_MS = 300L
    }
}
