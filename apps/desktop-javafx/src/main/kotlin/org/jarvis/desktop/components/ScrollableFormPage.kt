package org.jarvis.desktop.components

import javafx.application.Platform
import javafx.scene.Node
import javafx.scene.Parent
import javafx.scene.control.ScrollPane
import javafx.scene.control.TitledPane
import javafx.scene.layout.BorderPane
import javafx.scene.layout.Region

/**
 * Reusable three-region form page: a FIXED header, a SCROLLABLE body, and a
 * FIXED/sticky footer.
 *
 * This is a [BorderPane] so the header ([top]) and footer ([bottom]) never
 * scroll: only the [center] body is a [ScrollPane]. Callers typically host the
 * page inside an OUTER [ScrollPane] with `isFitToHeight = true` so the shell can
 * stretch the whole page to the viewport height — because a layout [BorderPane]
 * has an unbounded default `maxHeight`, `fitToHeight` sizes it to exactly the
 * viewport and the OUTER pane never scrolls; all overflow is handled by the
 * inner [bodyScroll]. That keeps the footer reachable even when the effective
 * window is small (e.g. 200% display scaling).
 *
 * The body [ScrollPane] is intentionally configured for form content:
 * `isFitToWidth = true` (no horizontal clipping, helper text wraps),
 * vertical bar `AS_NEEDED`, horizontal bar `NEVER`.
 */
class ScrollableFormPage(
    header: Node,
    body: Region,
    footer: Node
) : BorderPane() {

    /** The scrolling middle region. Exposed so callers can drive scroll-into-view. */
    val bodyScroll: ScrollPane = ScrollPane(body).apply {
        isFitToWidth = true
        hbarPolicy = ScrollPane.ScrollBarPolicy.NEVER
        vbarPolicy = ScrollPane.ScrollBarPolicy.AS_NEEDED
        // Keep the BorderPane's own min height small so an outer fitToHeight pane
        // never has to scroll the whole page (which would drag the footer off).
        minHeight = 0.0
        styleClass += "shell-route-scroll"
        styleClass += "shell-form-body-scroll"
    }

    init {
        styleClass += "shell-form-page"
        top = header
        center = bodyScroll
        bottom = footer
    }

    /**
     * Reveal [target] and give it keyboard focus: expand any collapsed
     * [TitledPane] ancestors, scroll the body so the node is visible, then
     * request focus. Focus is requested synchronously (so a headless test with a
     * Scene observes it immediately) and the scroll is re-applied after the next
     * pulse once the freshly expanded node has been laid out.
     */
    fun revealAndFocus(target: Node) {
        expandCollapsedAncestors(target)
        target.requestFocus()
        Platform.runLater {
            scrollIntoView(target)
            target.requestFocus()
        }
    }

    private fun expandCollapsedAncestors(target: Node) {
        var current: Parent? = target.parent
        while (current != null) {
            if (current is TitledPane) {
                current.isExpanded = true
            }
            current = current.parent
        }
    }

    private fun scrollIntoView(target: Node) {
        val content = bodyScroll.content ?: return
        val viewportHeight = bodyScroll.viewportBounds.height
        val contentHeight = content.boundsInLocal.height
        if (contentHeight <= 0.0 || contentHeight <= viewportHeight) {
            return
        }
        val boundsInScene = target.localToScene(target.boundsInLocal) ?: return
        val boundsInContent = content.sceneToLocal(boundsInScene) ?: return
        val scrollable = contentHeight - viewportHeight
        bodyScroll.vvalue = (boundsInContent.minY / scrollable).coerceIn(0.0, 1.0)
    }
}
