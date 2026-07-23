package org.jarvis.desktop.e2e.accessibility

import javafx.scene.control.ComboBox
import javafx.scene.control.DatePicker
import javafx.scene.control.ListView
import javafx.scene.control.TextField
import javafx.scene.input.KeyCode
import javafx.scene.input.KeyEvent
import org.jarvis.desktop.api.ApiClient
import org.jarvis.desktop.config.ConfigSource
import org.jarvis.desktop.config.ResolvedDesktopConfig
import org.jarvis.desktop.e2e.E2eFx
import org.jarvis.desktop.features.planner.PlannerReadModel.TodoTask
import org.jarvis.desktop.features.planner.PlannerTaskCell
import org.jarvis.desktop.features.planner.PlannerView
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Accessibility regression coverage for [PlannerView] and [PlannerTaskCell]:
 *  - the quick-add / filter controls (prompt-text only, no persistent Label) carry an
 *    explicit `accessibleText`;
 *  - Ctrl/Cmd+N and Ctrl/Cmd+F are wired as screen-local shortcuts, and — just as
 *    important — plain 'N'/'F' keystrokes (normal typing in the title/search fields)
 *    are NOT swallowed by the shortcut filter;
 *  - the virtualized task cell (graphic-only, `text` stays null) exposes a row summary
 *    via `accessibleText` since a screen reader would otherwise announce nothing.
 */
class PlannerAccessibilityE2eTest {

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
                apiGatewayReason = "planner accessibility test",
                usesManualEndpointOverride = true
            )
        }
    )

    private fun buildView(): PlannerView = E2eFx.onFx { PlannerView(deadApiClient()) }

    private fun keyPressed(code: KeyCode, shortcutDown: Boolean): KeyEvent =
        KeyEvent(KeyEvent.KEY_PRESSED, "", "", code, false, shortcutDown, false, false)

    @Test
    fun `quick-add and filter controls carry an explicit accessible name`() {
        assumeTrue(E2eFx.toolkitAvailable(), "JavaFX toolkit unavailable")
        val view = buildView()
        E2eFx.onFx {
            val textFields = E2eFx.findAll<TextField>(view)
            val titleField = textFields.first { it.promptText == "Add a task title" }
            val searchField = textFields.first { it.promptText == "Search tasks" }
            assertTrue(!titleField.accessibleText.isNullOrBlank(), "task title field needs an accessible name")
            assertTrue(!searchField.accessibleText.isNullOrBlank(), "search field needs an accessible name")

            val combos = E2eFx.findAll<ComboBox<*>>(view)
            assertTrue(combos.isNotEmpty(), "priority/filter combos should exist")
            combos.forEach {
                assertTrue(!it.accessibleText.isNullOrBlank(), "combo box '${it.value}' needs an accessible name")
            }

            val datePicker = requireNotNull(E2eFx.find<DatePicker>(view)) { "due-date picker present" }
            assertTrue(!datePicker.accessibleText.isNullOrBlank(), "due date picker needs an accessible name")

            val list = requireNotNull(E2eFx.find<ListView<*>>(view)) { "task list present" }
            assertTrue(!list.accessibleText.isNullOrBlank(), "task list needs an accessible name")
        }
    }

    @Test
    fun `Ctrl+N is consumed by the quick-add shortcut, but plain N is left alone for typing`() {
        assumeTrue(E2eFx.toolkitAvailable(), "JavaFX toolkit unavailable")
        val view = buildView()

        val reachedWithShortcut = E2eFx.onFx {
            var reached = false
            view.addEventHandler(KeyEvent.KEY_PRESSED) { if (it.code == KeyCode.N) reached = true }
            view.fireEvent(keyPressed(KeyCode.N, shortcutDown = true))
            reached
        }
        assertFalse(reachedWithShortcut, "Ctrl+N must be consumed by the quick-add shortcut filter")

        val reachedPlain = E2eFx.onFx {
            var reached = false
            view.addEventHandler(KeyEvent.KEY_PRESSED) { if (it.code == KeyCode.N) reached = true }
            view.fireEvent(keyPressed(KeyCode.N, shortcutDown = false))
            reached
        }
        assertTrue(reachedPlain, "typing a plain 'N' (e.g. into the title field) must NOT be swallowed")
    }

    @Test
    fun `Ctrl+F is consumed by the search shortcut, but plain F is left alone for typing`() {
        assumeTrue(E2eFx.toolkitAvailable(), "JavaFX toolkit unavailable")
        val view = buildView()

        val reachedWithShortcut = E2eFx.onFx {
            var reached = false
            view.addEventHandler(KeyEvent.KEY_PRESSED) { if (it.code == KeyCode.F) reached = true }
            view.fireEvent(keyPressed(KeyCode.F, shortcutDown = true))
            reached
        }
        assertFalse(reachedWithShortcut, "Ctrl+F must be consumed by the search shortcut filter")

        val reachedPlain = E2eFx.onFx {
            var reached = false
            view.addEventHandler(KeyEvent.KEY_PRESSED) { if (it.code == KeyCode.F) reached = true }
            view.fireEvent(keyPressed(KeyCode.F, shortcutDown = false))
            reached
        }
        assertTrue(reachedPlain, "typing a plain 'F' must NOT be swallowed")
    }

    @Test
    fun `task cell exposes a row summary via accessibleText and clears it when recycled empty`() {
        assumeTrue(E2eFx.toolkitAvailable(), "JavaFX toolkit unavailable")
        val zone = ZoneId.of("UTC")
        val cell = E2eFx.onFx {
            PlannerTaskCell(DateTimeFormatter.ofPattern("MMM d, HH:mm").withZone(zone), zone) { LocalDate.of(2026, 1, 1) }
        }
        val task = TodoTask(
            id = 1L,
            title = "Buy milk",
            description = null,
            priority = "HIGH",
            status = "TODO",
            dueDate = null,
            tags = listOf("errand"),
            recurrenceRule = null,
            recurrenceSourceTaskId = null
        )

        E2eFx.onFx {
            cell.renderForTest(task, empty = false)
            val summary = cell.accessibleText
            assertTrue(!summary.isNullOrBlank(), "a graphic-only cell needs an accessibleText row summary")
            assertTrue(summary!!.contains("Buy milk"), "row summary should mention the task title: $summary")
            assertTrue(summary.contains("HIGH", ignoreCase = true), "row summary should mention priority: $summary")

            // Recycled back to empty (JavaFX virtualization reuses cells) — the stale summary
            // must not linger and be announced for what is now a blank row.
            cell.renderForTest(null, empty = true)
            assertNull(cell.accessibleText, "an emptied/recycled cell must clear its accessibleText")
        }
    }
}
