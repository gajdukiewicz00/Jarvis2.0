package org.jarvis.desktop.shell

import javafx.application.Platform
import javafx.geometry.Insets
import javafx.geometry.Pos
import javafx.scene.Node
import javafx.scene.control.Label
import javafx.scene.control.ScrollPane
import javafx.scene.control.ToggleButton
import javafx.scene.control.ToggleGroup
import javafx.scene.layout.Priority
import javafx.scene.layout.VBox
import java.util.EnumMap

/**
 * Left navigation. Structure (fixes the "nav items become unreachable when the window is small or
 * scaled" problem):
 *
 *   VBox (this)
 *   ├─ ScrollPane  ← the grouped nav items, vertically SCROLLABLE (Vgrow), fitToWidth, no h-scroll
 *   └─ Label       ← fixed footer, ALWAYS reachable (never inside the scroll)
 *
 * Items are grouped under their authoritative task-first [NavSection] (Home / Assistant / Planner /
 * Finance / Memory / Automation / Security / Diagnostics / Settings), in section order. The caller
 * passes the destinations to show — the shell passes only PRIMARY routes, so near-duplicate
 * destinations (e.g. Home under Control Center, Finance Review under Finance) do not clutter the
 * sidebar; they stay reachable via the command palette and links from their parent screen. The
 * active route (or, for a secondary route, its parent) is auto-scrolled into view.
 */
class ShellNavPane(
    private val navigator: ShellNavigator,
    private val visibleRoutes: List<ShellRoute> = ShellRoute.entries
) : VBox() {
    private val routeGroup = ToggleGroup()
    private val navButtons = EnumMap<ShellRoute, ToggleButton>(ShellRoute::class.java)
    private val itemsBox = VBox(3.0).apply { styleClass += "shell-nav-items" }
    private val scroll = ScrollPane(itemsBox).apply {
        styleClass += "shell-nav-scroll"
        isFitToWidth = true
        hbarPolicy = ScrollPane.ScrollBarPolicy.NEVER
        vbarPolicy = ScrollPane.ScrollBarPolicy.AS_NEEDED
    }
    private val routeListener: (ShellRoute) -> Unit = { route ->
        // A secondary route (reachable via the palette / parent-screen links) has no button of its
        // own — highlight its parent primary destination so the sidebar still reflects "where you are".
        val navRoute = if (navButtons.containsKey(route)) route else route.parent
        navRoute?.let { navButtons[it] }?.let {
            it.isSelected = true
            scrollIntoView(it)
        }
    }

    init {
        styleClass += "shell-nav"
        padding = Insets(16.0, 10.0, 12.0, 10.0)
        prefWidth = 224.0
        minWidth = 224.0
        spacing = 8.0

        // Group the given routes under their authoritative task-first section (ShellRoute.section),
        // in NavSection order. The route registry is the single source of truth — no duplicated
        // route list lives here — so a route can never be silently dropped from navigation.
        NavSection.entries.forEach { section ->
            val inSection = visibleRoutes.filter { it.section == section }
            if (inSection.isNotEmpty()) addGroup(section.displayName, inSection)
        }

        VBox.setVgrow(scroll, Priority.ALWAYS)
        val footer = Label("Jarvis · local-first").apply {
            styleClass += "shell-nav-footer"
            isWrapText = true
        }
        children.addAll(scroll, footer)

        navigator.addListener(routeListener)
    }

    /** An EXPANDABLE group: a clickable header toggles the visibility of its child route buttons. */
    private fun addGroup(title: String, routes: List<ShellRoute>) {
        val childBox = VBox(3.0)
        routes.forEach { childBox.children += navButton(it) }
        val header = ToggleButton(title).apply {
            isSelected = true
            styleClass += "shell-nav-group"
            maxWidth = Double.MAX_VALUE
            alignment = Pos.CENTER_LEFT
            selectedProperty().addListener { _, _, expanded ->
                childBox.isVisible = expanded
                childBox.isManaged = expanded
            }
            // Keep the group expanded if the active route lives inside it.
            setOnAction { /* toggle handled by selectedProperty */ }
        }
        itemsBox.children += header
        itemsBox.children += childBox
    }

    private fun navButton(route: ShellRoute): ToggleButton = ToggleButton(route.navLabel).apply {
        toggleGroup = routeGroup
        maxWidth = Double.MAX_VALUE
        alignment = Pos.CENTER_LEFT
        isWrapText = true
        styleClass += "shell-nav-button"
        setOnAction { navigator.navigateTo(route) }
        navButtons[route] = this
    }

    /** Scroll the nav so [node] is visible (only enough to reveal it — not aggressively centered). */
    private fun scrollIntoView(node: Node) {
        Platform.runLater {
            val content = scroll.content ?: return@runLater
            val viewportH = scroll.viewportBounds.height
            val contentH = content.boundsInLocal.height
            if (contentH <= viewportH) return@runLater
            val nodeMinY = node.boundsInParent.minY
            val nodeMaxY = node.boundsInParent.maxY
            val currentTop = scroll.vvalue * (contentH - viewportH)
            val newTop = when {
                nodeMinY < currentTop -> nodeMinY
                nodeMaxY > currentTop + viewportH -> nodeMaxY - viewportH
                else -> return@runLater
            }
            scroll.vvalue = (newTop / (contentH - viewportH)).coerceIn(0.0, 1.0)
        }
    }

    fun dispose() {
        navigator.removeListener(routeListener)
    }
}
