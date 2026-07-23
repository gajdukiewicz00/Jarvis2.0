package org.jarvis.desktop.shell

import javafx.scene.control.ToggleButton
import org.jarvis.desktop.e2e.E2eFx
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test

/**
 * Proves the route dedup at the UI level: given the primary routes, the sidebar renders a button
 * for every primary destination, groups them under their task-first section header, and never
 * surfaces a secondary (near-duplicate) route as a top-level entry.
 */
class ShellNavPaneStructureTest {

    private val primary = ShellRoute.entries.filter { it.isPrimary }

    private fun labelsWithStyle(nav: ShellNavPane, style: String): Set<String> =
        E2eFx.findAll<ToggleButton>(nav)
            .filter { it.styleClass.contains(style) }
            .mapNotNull { it.text }
            .toSet()

    @Test
    fun `sidebar renders every primary destination and no secondary one`() {
        assumeTrue(E2eFx.toolkitAvailable(), "JavaFX toolkit unavailable")
        val nav = E2eFx.onFx { ShellNavPane(ShellNavigator(), primary) }
        try {
            val buttons = E2eFx.onFx { labelsWithStyle(nav, "shell-nav-button") }
            primary.forEach {
                assertTrue(buttons.contains(it.navLabel), "missing nav button for ${it.navLabel}")
            }
            listOf(
                ShellRoute.HOME, ShellRoute.VOICE_HELP, ShellRoute.FINANCE_REVIEW,
                ShellRoute.INSIGHTS, ShellRoute.SECURITY_SESSIONS, ShellRoute.AI, ShellRoute.LOGS
            ).forEach {
                assertFalse(
                    buttons.contains(it.navLabel),
                    "secondary route ${it.navLabel} must not appear as a sidebar destination"
                )
            }
        } finally {
            E2eFx.onFx { nav.dispose() }
        }
    }

    @Test
    fun `sidebar shows one section header per represented task-first section`() {
        assumeTrue(E2eFx.toolkitAvailable(), "JavaFX toolkit unavailable")
        val nav = E2eFx.onFx { ShellNavPane(ShellNavigator(), primary) }
        try {
            val headers = E2eFx.onFx { labelsWithStyle(nav, "shell-nav-group") }
            val expected = primary.map { it.section.displayName }.toSet()
            assertEquals(expected, headers)
        } finally {
            E2eFx.onFx { nav.dispose() }
        }
    }
}
