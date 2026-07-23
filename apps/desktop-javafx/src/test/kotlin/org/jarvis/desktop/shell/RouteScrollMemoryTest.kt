package org.jarvis.desktop.shell

import javafx.scene.control.ScrollPane
import javafx.scene.layout.Region
import org.jarvis.desktop.e2e.E2eFx
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test

class RouteScrollMemoryTest {

    @Test
    fun `captures and returns a route position`() {
        val memory = RouteScrollMemory()
        memory.capture(ShellRoute.PLANNER, 0.4, 0.1)
        assertEquals(RouteScrollMemory.Position(0.4, 0.1), memory.positionFor(ShellRoute.PLANNER))
    }

    @Test
    fun `excludes chat so ChatScrollController stays authoritative`() {
        val memory = RouteScrollMemory()
        memory.capture(ShellRoute.BRAIN, 0.9, 0.0)
        assertNull(memory.positionFor(ShellRoute.BRAIN), "chat scroll must not be stored here")
    }

    @Test
    fun `clamps out-of-range fractions to a valid 0 to 1`() {
        val memory = RouteScrollMemory()
        memory.capture(ShellRoute.FINANCE, vvalue = 5.0, hvalue = -1.0)
        assertEquals(RouteScrollMemory.Position(1.0, 0.0), memory.positionFor(ShellRoute.FINANCE))
    }

    @Test
    fun `retention is bounded and evicts least-recently-used routes`() {
        val memory = RouteScrollMemory(maxRoutes = 2)
        memory.capture(ShellRoute.HOME, 0.1, 0.0)
        memory.capture(ShellRoute.PLANNER, 0.2, 0.0)
        // Touch HOME so PLANNER becomes the least-recently-used entry.
        assertEquals(0.1, memory.positionFor(ShellRoute.HOME)?.vvalue)
        memory.capture(ShellRoute.FINANCE, 0.3, 0.0)
        assertEquals(2, memory.size())
        assertNull(memory.positionFor(ShellRoute.PLANNER), "LRU entry should be evicted past the cap")
        assertEquals(0.1, memory.positionFor(ShellRoute.HOME)?.vvalue)
        assertEquals(0.3, memory.positionFor(ShellRoute.FINANCE)?.vvalue)
    }

    @Test
    fun `clear drops all sensitive state`() {
        val memory = RouteScrollMemory()
        memory.capture(ShellRoute.MEMORY, 0.5, 0.0)
        memory.capture(ShellRoute.DIAGNOSTICS, 0.6, 0.0)
        memory.clear()
        assertEquals(0, memory.size())
        assertNull(memory.positionFor(ShellRoute.MEMORY))
    }

    @Test
    fun `forget drops a single route`() {
        val memory = RouteScrollMemory()
        memory.capture(ShellRoute.MEMORY, 0.5, 0.0)
        memory.capture(ShellRoute.DIAGNOSTICS, 0.6, 0.0)
        memory.forget(ShellRoute.MEMORY)
        assertNull(memory.positionFor(ShellRoute.MEMORY))
        assertEquals(0.6, memory.positionFor(ShellRoute.DIAGNOSTICS)?.vvalue)
    }

    @Test
    fun `save then restore round-trips a real ScrollPane position`() {
        assumeTrue(E2eFx.toolkitAvailable(), "JavaFX toolkit unavailable")
        val memory = RouteScrollMemory()
        E2eFx.onFx {
            val scroll = ScrollPane(Region().apply { prefHeight = 5000.0; prefWidth = 5000.0 })
            scroll.vvalue = 0.5
            scroll.hvalue = 0.25
            memory.save(ShellRoute.PLANNER, scroll)
            // Simulate leaving and coming back to a reset pane.
            scroll.vvalue = 0.0
            scroll.hvalue = 0.0
            memory.restore(ShellRoute.PLANNER, scroll)
            assertEquals(0.5, scroll.vvalue, 1e-6)
            assertEquals(0.25, scroll.hvalue, 1e-6)
        }
    }

    @Test
    fun `restore with no memory leaves the pane untouched`() {
        assumeTrue(E2eFx.toolkitAvailable(), "JavaFX toolkit unavailable")
        val memory = RouteScrollMemory()
        E2eFx.onFx {
            val scroll = ScrollPane(Region().apply { prefHeight = 5000.0 })
            scroll.vvalue = 0.3
            memory.restore(ShellRoute.HOME, scroll)
            assertEquals(0.3, scroll.vvalue, 1e-6, "no memory should not force a jump to top")
        }
    }
}
