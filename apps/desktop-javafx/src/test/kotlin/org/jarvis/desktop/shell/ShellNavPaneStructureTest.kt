package org.jarvis.desktop.shell

import javafx.scene.control.ToggleButton
import org.jarvis.desktop.e2e.E2eFx
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test

/**
 * The sidebar renders EXACTLY the nine primary destinations from [NavTree], each an expandable group
 * whose children are the specified sub-destinations. Proves the "nine top-level destinations, no more"
 * requirement at the UI level.
 */
class ShellNavPaneStructureTest {

    private fun labelsWithStyle(nav: ShellNavPane, style: String): List<String> =
        E2eFx.findAll<ToggleButton>(nav)
            .filter { it.styleClass.contains(style) }
            .mapNotNull { it.text }

    @Test
    fun `sidebar shows exactly the nine primary destinations`() {
        assumeTrue(E2eFx.toolkitAvailable(), "JavaFX toolkit unavailable")
        val nav = E2eFx.onFx { ShellNavPane(ShellNavigator()) }
        try {
            val groups = E2eFx.onFx { labelsWithStyle(nav, "shell-nav-group") }
            assertEquals(
                listOf("Home", "Assistant", "Planner", "Finance", "Memory", "Automation", "Security", "Diagnostics", "Settings"),
                groups,
                "exactly nine primary destinations, in order"
            )
        } finally {
            E2eFx.onFx { nav.dispose() }
        }
    }

    @Test
    fun `every NavTree child renders under its group`() {
        assumeTrue(E2eFx.toolkitAvailable(), "JavaFX toolkit unavailable")
        val nav = E2eFx.onFx { ShellNavPane(ShellNavigator()) }
        try {
            val childLabels = E2eFx.onFx { labelsWithStyle(nav, "shell-nav-child") }.toSet()
            val expected = NavTree.GROUPS.flatMap { it.children }.map { it.label }.toSet()
            assertEquals(expected, childLabels, "all declared child destinations render")
            // Spot-check the specified hierarchy is present.
            listOf("Chat", "Voice", "History", "Today", "Focus", "PC Control", "Agents", "Logs", "AI Runtime")
                .forEach { assertTrue(childLabels.contains(it), "child '$it' should render") }
        } finally {
            E2eFx.onFx { nav.dispose() }
        }
    }

    @Test
    fun `firing a child navigates to its route and view hint`() {
        assumeTrue(E2eFx.toolkitAvailable(), "JavaFX toolkit unavailable")
        val navigator = ShellNavigator(ShellRoute.CONTROL_CENTER)
        val nav = E2eFx.onFx { ShellNavPane(navigator) }
        try {
            E2eFx.onFx {
                E2eFx.findAll<ToggleButton>(nav)
                    .first { it.styleClass.contains("shell-nav-child") && it.text == "Focus" }
                    .fire()
            }
            E2eFx.onFx {
                assertEquals(ShellRoute.PLANNER, navigator.currentRoute())
                assertEquals("focus", navigator.consumePendingViewHint())
            }
        } finally {
            E2eFx.onFx { nav.dispose() }
        }
    }
}
