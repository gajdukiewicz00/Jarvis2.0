package org.jarvis.desktop.e2e.accessibility

import javafx.scene.Scene
import javafx.scene.input.KeyCombination
import org.jarvis.desktop.e2e.E2eFx
import org.jarvis.desktop.shell.ShellRoot
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test

/**
 * Confirms the "Ctrl/Cmd+," (open Settings) global shortcut this pass adds is actually
 * registered, mirroring the existing "Ctrl/Cmd+K" command-palette accelerator.
 *
 * [ShellRoot.registerAccelerators] only runs once the root is attached to a real
 * [Scene] (`sceneProperty()` listener) — no [javafx.stage.Stage]/`show()` is needed for
 * that (accelerators are plain Scene-level data, not windowing state), and other tests
 * in this suite already wrap views in a bare `Scene(...)` safely. [ShellRoot] itself is
 * already stress-tested (construct/navigate/shutdown) by `ShellRootE2eTest`; this only
 * adds the Scene-attachment step needed to observe `Scene.accelerators`.
 */
class ShellRootAcceleratorAccessibilityE2eTest {

    @Test
    fun `Ctrl+comma is registered as a Settings accelerator once attached to a scene`() {
        assumeTrue(E2eFx.toolkitAvailable(), "JavaFX toolkit unavailable")
        val shell = E2eFx.onFx { ShellRoot(onLogoutRequested = {}) }
        try {
            E2eFx.onFx { Scene(shell) }
            E2eFx.waitForFx(description = "accelerators registered") {
                shell.scene?.accelerators?.isNotEmpty() == true
            }
            E2eFx.onFx {
                val accelerators = requireNotNull(shell.scene) { "shell must be attached to a scene" }.accelerators
                val combos = accelerators.keys.map { it.displayText }
                assertTrue(
                    combos.any { it.contains("Comma", ignoreCase = true) || it.contains(",") },
                    "expected a Ctrl/Cmd+, accelerator among: $combos"
                )
                // The existing Ctrl/Cmd+K palette accelerator must still be present too.
                val hasPaletteAccelerator = accelerators.keys.any { it == KeyCombination.keyCombination("Shortcut+K") }
                assertTrue(hasPaletteAccelerator, "the pre-existing command-palette accelerator must be unaffected")
            }
        } finally {
            E2eFx.onFx { shell.shutdown() }
        }
    }
}
