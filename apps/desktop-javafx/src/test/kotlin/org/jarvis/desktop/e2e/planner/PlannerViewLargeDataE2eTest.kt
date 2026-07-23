package org.jarvis.desktop.e2e.planner

import javafx.scene.control.Button
import javafx.scene.control.ListView
import javafx.scene.control.TextField
import javafx.scene.layout.VBox
import org.jarvis.desktop.api.ApiClient
import org.jarvis.desktop.config.ConfigSource
import org.jarvis.desktop.config.ResolvedDesktopConfig
import org.jarvis.desktop.e2e.E2eFx
import org.jarvis.desktop.features.planner.InMemoryPlannerService
import org.jarvis.desktop.features.planner.PlannerFilter
import org.jarvis.desktop.features.planner.PlannerFixtures
import org.jarvis.desktop.features.planner.PlannerReadModel.TodoTask
import org.jarvis.desktop.features.planner.PlannerView
import org.jarvis.desktop.features.planner.PlannerViewMode
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import java.time.Clock
import java.util.Locale

/**
 * Item-level (NOT cell-text) headless E2E for the redesigned, virtualized planner.
 * Because JavaFX cells are virtualized and no Scene/skin is attached headlessly,
 * these assert on `listView.items` + selection rather than rendered cell text.
 *
 * The view is injected with an [InMemoryPlannerService] over 1,000 fixtures and a
 * fixed clock pinned to [PlannerFixtures.REFERENCE_INSTANT], so the Today / All /
 * Completed lenses are deterministic.
 */
class PlannerViewLargeDataE2eTest {

    private val clock: Clock = Clock.fixed(PlannerFixtures.REFERENCE_INSTANT, PlannerFixtures.REFERENCE_ZONE)

    private fun buildView(service: InMemoryPlannerService): PlannerView =
        E2eFx.onFx { PlannerView(deadApiClient(), readModel = service, clock = clock) }

    @Suppress("UNCHECKED_CAST")
    private fun listView(view: PlannerView): ListView<TodoTask> =
        E2eFx.find<ListView<*>>(view)!! as ListView<TodoTask>

    private fun items(view: PlannerView): List<TodoTask> = listView(view).items.toList()

    private fun awaitLoaded(view: PlannerView) {
        E2eFx.onFx { view.onRouteActivated() }
        E2eFx.waitForFx(description = "initial snapshot loaded") { E2eFx.hasText(view, "Loaded 1000 task") }
    }

    @Test
    fun `route activation binds all tasks and the list is virtualized`() {
        assumeTrue(E2eFx.toolkitAvailable(), "JavaFX toolkit unavailable — skipping")
        val service = InMemoryPlannerService(PlannerFixtures.tasks(1000))
        val view = buildView(service)
        awaitLoaded(view)

        E2eFx.onFx { view.selectView(PlannerViewMode.ALL) }
        E2eFx.waitForFx(description = "all 1000 tasks bound") { items(view).size == 1000 }

        E2eFx.onFx {
            assertTrue(E2eFx.findAll<ListView<*>>(view).isNotEmpty(), "planner renders a virtualized ListView")
            assertEquals(1000, listView(view).items.size)
            val vboxes = E2eFx.findAll<VBox>(view).size
            assertTrue(vboxes < 50, "virtualized: expected no per-task VBox explosion but found $vboxes")
        }
    }

    @Test
    fun `switching views and searching filters client-side without touching the backend`() {
        assumeTrue(E2eFx.toolkitAvailable(), "JavaFX toolkit unavailable — skipping")
        val service = InMemoryPlannerService(PlannerFixtures.tasks(1000))
        val view = buildView(service)
        awaitLoaded(view)
        val loadsAfterInitial = service.loadCount.get()

        E2eFx.onFx { view.selectView(PlannerViewMode.COMPLETED) }
        E2eFx.waitForFx(description = "completed lens") {
            items(view).isNotEmpty() && items(view).all { it.status == "DONE" }
        }

        E2eFx.onFx { view.selectView(PlannerViewMode.ALL) }
        E2eFx.waitForFx(description = "all lens") { items(view).size == 1000 }

        E2eFx.onFx { E2eFx.findAll<TextField>(view).first { it.promptText == "Search tasks" }.text = "Task 3" }
        E2eFx.waitForFx(description = "search narrows client-side") {
            val visible = items(view)
            visible.isNotEmpty() && visible.size < 1000 && visible.all { it.title.contains("Task 3") }
        }

        assertEquals(loadsAfterInitial, service.loadCount.get(), "view switches + search are pure client-side (no reload)")
    }

    @Test
    fun `quick add creates the task and reveals it selected`() {
        assumeTrue(E2eFx.toolkitAvailable(), "JavaFX toolkit unavailable — skipping")
        val service = InMemoryPlannerService(PlannerFixtures.tasks(1000))
        val view = buildView(service)
        awaitLoaded(view)

        E2eFx.onFx {
            E2eFx.findAll<TextField>(view).first { it.promptText == "Add a task title" }.text = "Brand new task"
            E2eFx.findAll<Button>(view).first { it.text == "Add task" }.fire()
        }

        E2eFx.waitForFx(description = "created task is present and selected") {
            val created = items(view).firstOrNull { it.title == "Brand new task" }
            created != null && (listView(view).selectionModel.selectedItem as? TodoTask)?.id == created.id
        }
        E2eFx.onFx { assertEquals(1, service.createCount.get(), "exactly one create call") }
    }

    @Test
    fun `blank quick add is rejected client-side and reveals the title field`() {
        assumeTrue(E2eFx.toolkitAvailable(), "JavaFX toolkit unavailable — skipping")
        val service = InMemoryPlannerService(PlannerFixtures.tasks(10))
        val view = buildView(service)
        E2eFx.onFx { view.onRouteActivated() }
        E2eFx.waitForFx(description = "loaded") { E2eFx.hasText(view, "Loaded 10 task") }
        val createsBefore = service.createCount.get()

        E2eFx.onFx {
            E2eFx.findAll<TextField>(view).first { it.promptText == "Add a task title" }.text = ""
            E2eFx.findAll<Button>(view).first { it.text == "Add task" }.fire()
        }

        E2eFx.onFx {
            assertTrue(E2eFx.hasText(view, "Task title is required"), "validation feedback shown")
            assertEquals(createsBefore, service.createCount.get(), "no backend create for a blank title")
        }
    }

    @Test
    fun `completing a task moves it into the Completed view`() {
        assumeTrue(E2eFx.toolkitAvailable(), "JavaFX toolkit unavailable — skipping")
        val service = InMemoryPlannerService(PlannerFixtures.tasks(1000))
        val view = buildView(service)
        awaitLoaded(view)

        E2eFx.onFx { view.selectView(PlannerViewMode.ALL) }
        E2eFx.waitForFx(description = "all lens ready") { items(view).size == 1000 }

        val completedId = E2eFx.onFx {
            val open = items(view).first { PlannerFilter.isOpen(it) }
            listView(view).selectionModel.select(open)
            open.id
        }
        E2eFx.onFx { view.completeSelected() }
        E2eFx.waitForFx(description = "completion confirmed") { E2eFx.hasText(view, "Task completed") }

        E2eFx.onFx { view.selectView(PlannerViewMode.COMPLETED) }
        E2eFx.waitForFx(description = "completed task appears in Completed lens") {
            items(view).any { it.id == completedId && it.status == "DONE" }
        }
    }

    @Test
    fun `selection is preserved by id across a refresh`() {
        assumeTrue(E2eFx.toolkitAvailable(), "JavaFX toolkit unavailable — skipping")
        val service = InMemoryPlannerService(PlannerFixtures.tasks(1000))
        val view = buildView(service)
        awaitLoaded(view)
        E2eFx.onFx { view.selectView(PlannerViewMode.ALL) }
        E2eFx.waitForFx(description = "all lens ready") { items(view).size == 1000 }

        val selectedId = E2eFx.onFx {
            val target = items(view)[500]
            listView(view).selectionModel.select(target)
            target.id
        }

        E2eFx.onFx { view.onRouteActivated() }
        E2eFx.waitForFx(description = "reload keeps the same selected id") {
            (listView(view).selectionModel.selectedItem as? TodoTask)?.id == selectedId
        }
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
                apiGatewayReason = "large-data e2e",
                usesManualEndpointOverride = true,
            )
        },
    )
}
