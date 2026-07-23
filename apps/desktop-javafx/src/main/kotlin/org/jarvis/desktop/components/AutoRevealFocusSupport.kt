package org.jarvis.desktop.components

import javafx.application.Platform
import javafx.beans.value.ChangeListener
import javafx.scene.Node
import javafx.scene.Scene
import javafx.scene.control.ScrollPane
import javafx.scene.control.TitledPane

/**
 * Reveals a newly-focused, off-screen control inside its owning [ScrollPane] — just enough to make
 * it visible, with NO aggressive centering, without yanking a control that is already visible, and
 * without fighting the user's manual scroll. Collapsed [TitledPane] ancestors are expanded first so
 * a focused control inside a disclosure becomes reachable.
 *
 * Attach with [attach]; it tracks the scene's focus owner only while the ScrollPane is showing.
 * Call [dispose] when the owning screen is disposed to remove every listener (no leaks). Removal
 * from a scene also detaches automatically.
 *
 * The scroll math lives in the pure [computeRevealVvalue] so it can be unit-tested without a toolkit.
 */
class AutoRevealFocusSupport private constructor(private val scroll: ScrollPane) {

    @Volatile private var disposed = false
    private var attachedScene: Scene? = null
    private var focusListener: ChangeListener<in Node>? = null

    private val sceneListener = ChangeListener<Scene?> { _, _, newScene ->
        detachFromScene()
        attachToScene(newScene)
    }

    private fun start() {
        scroll.sceneProperty().addListener(sceneListener)
        attachToScene(scroll.scene)
    }

    private fun attachToScene(scene: Scene?) {
        if (scene == null || disposed) return
        val listener = ChangeListener<Node> { _, _, focused -> if (focused != null) onFocusChanged(focused) }
        scene.focusOwnerProperty().addListener(listener)
        attachedScene = scene
        focusListener = listener
    }

    private fun detachFromScene() {
        val scene = attachedScene
        val listener = focusListener
        if (scene != null && listener != null) scene.focusOwnerProperty().removeListener(listener)
        attachedScene = null
        focusListener = null
    }

    private fun onFocusChanged(focused: Node) {
        if (disposed || !isInsideContent(focused)) return
        expandCollapsedAncestors(focused)
        // Defer so layout from any disclosure expansion settles before we measure.
        Platform.runLater { if (!disposed) revealIfNeeded(focused) }
    }

    private fun isInsideContent(node: Node): Boolean {
        val content = scroll.content ?: return false
        var current: Node? = node
        while (current != null) {
            if (current === content) return true
            if (current === scroll) return true
            current = current.parent
        }
        return false
    }

    private fun expandCollapsedAncestors(node: Node) {
        var current: Node? = node
        while (current != null) {
            (current as? TitledPane)?.let { if (!it.isExpanded) it.isExpanded = true }
            current = current.parent
        }
    }

    private fun revealIfNeeded(node: Node) {
        val content = scroll.content ?: return
        val viewportH = scroll.viewportBounds.height
        val contentH = content.boundsInLocal.height
        val boundsInScene = node.localToScene(node.boundsInLocal) ?: return
        val boundsInContent = content.sceneToLocal(boundsInScene) ?: return
        val newVvalue = computeRevealVvalue(
            nodeMinY = boundsInContent.minY,
            nodeMaxY = boundsInContent.maxY,
            currentVvalue = scroll.vvalue,
            viewportHeight = viewportH,
            contentHeight = contentH
        ) ?: return
        scroll.vvalue = newVvalue
    }

    fun dispose() {
        disposed = true
        scroll.sceneProperty().removeListener(sceneListener)
        detachFromScene()
    }

    companion object {
        /** Attach reveal-on-focus behaviour to [scroll]. */
        fun attach(scroll: ScrollPane): AutoRevealFocusSupport =
            AutoRevealFocusSupport(scroll).also { it.start() }

        /**
         * Pure minimal-reveal calculation. Returns the new `vvalue` (0..1) needed to bring the node
         * into view, or `null` when nothing should move (node already visible, or content fits the
         * viewport). Bringing an above-viewport node to the top or a below-viewport node to the
         * bottom edge — never recentering. Deterministic and toolkit-free for unit testing.
         */
        fun computeRevealVvalue(
            nodeMinY: Double,
            nodeMaxY: Double,
            currentVvalue: Double,
            viewportHeight: Double,
            contentHeight: Double
        ): Double? {
            if (contentHeight <= 0.0 || viewportHeight <= 0.0 || contentHeight <= viewportHeight) return null
            val scrollable = contentHeight - viewportHeight
            val viewTop = currentVvalue.coerceIn(0.0, 1.0) * scrollable
            val viewBottom = viewTop + viewportHeight
            val newTop = when {
                nodeMinY < viewTop -> nodeMinY
                nodeMaxY > viewBottom -> nodeMaxY - viewportHeight
                else -> return null
            }
            return (newTop / scrollable).coerceIn(0.0, 1.0)
        }
    }
}
