package org.jarvis.desktop.components

import javafx.scene.Scene
import javafx.scene.control.ScrollPane
import javafx.scene.control.TextField
import javafx.scene.control.TitledPane
import javafx.scene.layout.Region
import javafx.scene.layout.VBox
import javafx.stage.Stage
import org.jarvis.desktop.e2e.E2eFx
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test

class AutoRevealFocusSupportTest {

    // --- Pure reveal math (no toolkit) ---

    @Test
    fun `no scroll when content fits the viewport`() {
        assertNull(
            AutoRevealFocusSupport.computeRevealVvalue(
                nodeMinY = 10.0, nodeMaxY = 40.0, currentVvalue = 0.0,
                viewportHeight = 500.0, contentHeight = 400.0
            )
        )
    }

    @Test
    fun `no scroll when the node is already visible`() {
        // viewport shows content [0,500] at vvalue 0; node at [100,140] is inside.
        assertNull(
            AutoRevealFocusSupport.computeRevealVvalue(
                nodeMinY = 100.0, nodeMaxY = 140.0, currentVvalue = 0.0,
                viewportHeight = 500.0, contentHeight = 1000.0
            )
        )
    }

    @Test
    fun `reveals a node below the viewport by bringing its bottom edge into view`() {
        // content 1000, viewport 500, scrollable 500. At top, viewport=[0,500]. Node [800,840] is below.
        val v = AutoRevealFocusSupport.computeRevealVvalue(
            nodeMinY = 800.0, nodeMaxY = 840.0, currentVvalue = 0.0,
            viewportHeight = 500.0, contentHeight = 1000.0
        )
        // newTop = 840 - 500 = 340 -> vvalue = 340/500 = 0.68
        assertEquals(0.68, v!!, 1e-6)
    }

    @Test
    fun `reveals a node above the viewport by bringing its top into view`() {
        // scrolled down: vvalue 0.8 -> viewTop = 400, viewport [400,900]. Node [100,140] is above.
        val v = AutoRevealFocusSupport.computeRevealVvalue(
            nodeMinY = 100.0, nodeMaxY = 140.0, currentVvalue = 0.8,
            viewportHeight = 500.0, contentHeight = 1000.0
        )
        // newTop = 100 -> vvalue = 100/500 = 0.2
        assertEquals(0.2, v!!, 1e-6)
    }

    @Test
    fun `clamps the computed vvalue into 0 to 1`() {
        val v = AutoRevealFocusSupport.computeRevealVvalue(
            nodeMinY = 4000.0, nodeMaxY = 4040.0, currentVvalue = 0.0,
            viewportHeight = 500.0, contentHeight = 1000.0
        )
        assertEquals(1.0, v!!, 1e-6)
    }

    // --- Listener wiring + disclosure expansion (toolkit) ---

    @Test
    fun `focusing an off-screen field inside a collapsed disclosure expands and reveals it`() {
        assumeTrue(E2eFx.toolkitAvailable(), "JavaFX toolkit unavailable")
        val bottomField = TextField().apply { isFocusTraversable = true }
        val support = E2eFx.onFx {
            val disclosure = TitledPane("Advanced", VBox(bottomField)).apply { isExpanded = false }
            val content = VBox(Region().apply { prefHeight = 2000.0 }, disclosure)
            val scroll = ScrollPane(content).apply { prefViewportHeight = 400.0; prefViewportWidth = 300.0 }
            val stage = Stage().apply { scene = Scene(scroll, 300.0, 400.0); show() }
            scroll.applyCss(); scroll.layout()
            stage // keep a ref alive via closure
            AutoRevealFocusSupport.attach(scroll)
        }
        try {
            E2eFx.onFx { bottomField.requestFocus() }
            E2eFx.waitForFx(description = "collapsed disclosure expands on focus") {
                (bottomField.parent?.parent as? TitledPane)?.isExpanded == true ||
                    generateSequence<javafx.scene.Node>(bottomField) { it.parent }
                        .filterIsInstance<TitledPane>().firstOrNull()?.isExpanded == true
            }
            E2eFx.onFx {
                val expanded = generateSequence<javafx.scene.Node>(bottomField) { it.parent }
                    .filterIsInstance<TitledPane>().first().isExpanded
                assertTrue(expanded, "the collapsed ancestor disclosure should be expanded")
            }
        } finally {
            E2eFx.onFx { support.dispose(); support.dispose() } // idempotent dispose must not throw
        }
    }
}
