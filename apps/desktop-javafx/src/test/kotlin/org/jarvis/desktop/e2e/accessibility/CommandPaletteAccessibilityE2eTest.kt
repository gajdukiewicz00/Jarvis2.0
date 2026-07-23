package org.jarvis.desktop.e2e.accessibility

import javafx.scene.control.ListView
import javafx.scene.control.TextField
import javafx.scene.input.KeyCode
import javafx.scene.input.KeyEvent
import org.jarvis.desktop.e2e.E2eFx
import org.jarvis.desktop.palette.CommandPaletteAction
import org.jarvis.desktop.palette.CommandPaletteOverlay
import org.jarvis.desktop.palette.PaletteEntry
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test

/**
 * Accessibility regression coverage for [CommandPaletteOverlay] (Ctrl+K).
 *
 * Does NOT assert on real `.isFocused` state — nothing else in this suite relies on
 * live JavaFX focus tracking, and a shown [javafx.stage.Stage] is documented elsewhere
 * in this suite as disturbing the shared headless toolkit (see the gated
 * `*SnapshotTest` diagnostics). Instead this follows the same "probe handler never
 * reached" technique already established in `ScrollableDialogTest` to prove a
 * capturing-phase filter consumed a key event before it could propagate further.
 */
class CommandPaletteAccessibilityE2eTest {

    private fun tabPressed(shiftDown: Boolean = false): KeyEvent =
        KeyEvent(KeyEvent.KEY_PRESSED, "", "", KeyCode.TAB, shiftDown, false, false, false)

    private fun buildOverlay(): CommandPaletteOverlay {
        val entries = listOf(
            CommandPaletteAction(PaletteEntry("route-settings", "Settings", "Navigate")) {}
        )
        return CommandPaletteOverlay(entries = entries, onClose = {})
    }

    @Test
    fun `search field and results list carry a programmatic accessible name`() {
        assumeTrue(E2eFx.toolkitAvailable(), "JavaFX toolkit unavailable")
        val overlay = E2eFx.onFx { buildOverlay() }

        E2eFx.onFx {
            val field = requireNotNull(E2eFx.find<TextField>(overlay)) { "search field present" }
            val list = requireNotNull(E2eFx.find<ListView<*>>(overlay)) { "results list present" }
            assertTrue(!field.accessibleText.isNullOrBlank(), "search field must have an accessible name")
            assertTrue(!list.accessibleText.isNullOrBlank(), "results list must have an accessible name")
        }
    }

    @Test
    fun `Tab is consumed by the palette's focus trap instead of leaking to background content`() {
        assumeTrue(E2eFx.toolkitAvailable(), "JavaFX toolkit unavailable")
        val overlay = E2eFx.onFx { buildOverlay() }

        val reachedBackground = E2eFx.onFx {
            var reached = false
            // A downstream handler on the SAME node: filters (capturing) run first, so if
            // the palette's Tab filter consumes the event, this bubble-phase handler on the
            // overlay itself never sees it — the same technique ScrollableDialogTest uses to
            // verify Escape consumption without depending on the fired event's own (unreliable,
            // copied-on-redispatch) isConsumed flag.
            overlay.addEventHandler(KeyEvent.KEY_PRESSED) { if (it.code == KeyCode.TAB) reached = true }
            overlay.fireEvent(tabPressed())
            reached
        }
        assertFalse(
            reachedBackground,
            "Tab must be consumed inside the palette (focus trap), never left to bubble toward background chrome"
        )
    }

    @Test
    fun `shift-Tab is also consumed (backward cycling stays trapped too)`() {
        assumeTrue(E2eFx.toolkitAvailable(), "JavaFX toolkit unavailable")
        val overlay = E2eFx.onFx { buildOverlay() }

        val reachedBackground = E2eFx.onFx {
            var reached = false
            overlay.addEventHandler(KeyEvent.KEY_PRESSED) { if (it.code == KeyCode.TAB) reached = true }
            overlay.fireEvent(tabPressed(shiftDown = true))
            reached
        }
        assertFalse(reachedBackground, "Shift+Tab must also be trapped inside the palette")
    }
}
