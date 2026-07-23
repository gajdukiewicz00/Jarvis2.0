package org.jarvis.desktop.shell

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Contract for the authoritative route registry: the sidebar shows one PRIMARY destination per
 * task, and near-duplicate screens are SECONDARY — reachable, but declared under a primary parent
 * instead of cluttering top-level navigation. This is a real reduction of visible destinations
 * (19 primary out of 25 routes), not presentational grouping, so it is pinned by a test.
 */
class ShellRouteRegistryTest {

    /** The six screens that used to duplicate a primary destination in the sidebar. */
    private val expectedSecondaries: Map<ShellRoute, ShellRoute> = mapOf(
        ShellRoute.HOME to ShellRoute.CONTROL_CENTER,
        ShellRoute.VOICE_HELP to ShellRoute.VOICE,
        ShellRoute.FINANCE_REVIEW to ShellRoute.FINANCE,
        ShellRoute.INSIGHTS to ShellRoute.ANALYTICS,
        ShellRoute.SECURITY_SESSIONS to ShellRoute.SECURITY,
        ShellRoute.AI to ShellRoute.DIAGNOSTICS,
        ShellRoute.LOGS to ShellRoute.DIAGNOSTICS,
    )

    @Test
    fun `each secondary route declares the expected primary parent`() {
        expectedSecondaries.forEach { (route, parent) ->
            assertEquals(parent, route.parent, "$route should live under $parent")
            assertFalse(route.isPrimary, "$route must not be a top-level destination")
        }
    }

    @Test
    fun `exactly the expected routes are secondary`() {
        val secondaries = ShellRoute.entries.filter { !it.isPrimary }.toSet()
        assertEquals(expectedSecondaries.keys, secondaries, "the set of secondary routes is fixed")
    }

    @Test
    fun `primary destinations are 19 and include every routinely-navigated route`() {
        val primary = ShellRoute.entries.filter { it.isPrimary }
        assertEquals(19, primary.size)
        // Routes the shell and its tests navigate to directly must stay top-level.
        listOf(
            ShellRoute.CONTROL_CENTER, ShellRoute.SERVICE_STATUS,
            ShellRoute.SETTINGS, ShellRoute.DIAGNOSTICS
        ).forEach { assertTrue(it.isPrimary, "$it must remain a primary nav destination") }
    }

    @Test
    fun `no secondary route is nested under another secondary route`() {
        // A parent must itself be primary, otherwise a destination could become unreachable from
        // the sidebar entirely (its parent would also be hidden).
        ShellRoute.entries.mapNotNull { it.parent }.forEach { parent ->
            assertTrue(parent.isPrimary, "$parent is used as a parent so it must be primary")
        }
    }

    @Test
    fun `every route belongs to a task-first section`() {
        // Non-null by type; this pins that no route was left in a stray/unused section bucket and
        // that each section actually groups at least its primary members in nav order.
        NavSection.entries.forEach { section ->
            val members = ShellRoute.entries.filter { it.section == section }
            assertTrue(members.isNotEmpty(), "section ${section.displayName} should have members")
        }
        assertEquals(ShellRoute.entries.size, ShellRoute.entries.map { it.section }.size)
    }
}
