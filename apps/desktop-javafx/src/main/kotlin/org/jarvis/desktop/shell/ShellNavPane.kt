package org.jarvis.desktop.shell

import javafx.application.Platform
import javafx.geometry.Insets
import javafx.geometry.Pos
import javafx.scene.Node
import javafx.scene.control.Button
import javafx.scene.control.Label
import javafx.scene.control.ScrollPane
import javafx.scene.control.ToggleButton
import javafx.scene.layout.HBox
import javafx.scene.layout.Priority
import javafx.scene.layout.Region
import javafx.scene.layout.VBox

/**
 * Left navigation — EXACTLY nine primary destinations ([NavTree.GROUPS]), each an expandable group.
 *
 *   VBox (this)
 *   ├─ ScrollPane  ← the nine groups, vertically SCROLLABLE (Vgrow), fitToWidth, no h-scroll
 *   └─ Label       ← fixed footer, ALWAYS reachable (never inside the scroll)
 *
 * A group's PRIMARY button navigates to its destination; its chevron expands/collapses the indented
 * child destinations beneath it. Children deep-link (some via a [NavChild.viewHint]). The active
 * group (parent) and active child are both indicated; the active group auto-expands and scrolls into
 * view. All controls are focusable ToggleButtons/Buttons so the whole tree is keyboard-operable.
 */
class ShellNavPane(
    private val navigator: ShellNavigator,
    private val groups: List<NavGroup> = NavTree.GROUPS
) : VBox() {

    private class GroupUi(
        val group: NavGroup,
        val parentButton: ToggleButton,
        val expandToggle: ToggleButton?,
        val childBox: VBox,
        val childButtons: List<Pair<NavChild, ToggleButton>>,
    )

    private val groupUis = mutableListOf<GroupUi>()
    private val itemsBox = VBox(4.0).apply { styleClass += "shell-nav-items" }
    private val scroll = ScrollPane(itemsBox).apply {
        styleClass += "shell-nav-scroll"
        isFitToWidth = true
        hbarPolicy = ScrollPane.ScrollBarPolicy.NEVER
        vbarPolicy = ScrollPane.ScrollBarPolicy.AS_NEEDED
    }

    private val routeListener: (ShellRoute) -> Unit = { route -> highlightActive(route) }

    init {
        styleClass += "shell-nav"
        padding = Insets(16.0, 10.0, 12.0, 10.0)
        prefWidth = 232.0
        minWidth = 232.0
        spacing = 8.0

        groups.forEach { addGroup(it) }

        VBox.setVgrow(scroll, Priority.ALWAYS)
        val footer = Label("Jarvis · local-first").apply {
            styleClass += "shell-nav-footer"
            isWrapText = true
        }
        children.addAll(scroll, footer)

        navigator.addListener(routeListener)
    }

    private fun addGroup(group: NavGroup) {
        val childButtons = group.children.map { child -> child to childButton(child) }
        val childBox = VBox(2.0).apply {
            styleClass += "shell-nav-childbox"
            childButtons.forEach { children += it.second }
            isVisible = false
            isManaged = false
        }

        val parentButton = ToggleButton(group.title).apply {
            styleClass += "shell-nav-group"
            maxWidth = Double.MAX_VALUE
            alignment = Pos.CENTER_LEFT
            isFocusTraversable = true
            accessibleText = "${group.title} — primary navigation"
            HBox.setHgrow(this, Priority.ALWAYS)
            setOnAction {
                navigator.navigateTo(group.primary, group.primaryHint)
                if (group.hasChildren) setExpanded(this@apply, childBox, true)
            }
        }

        val expandToggle: ToggleButton? = if (group.hasChildren) {
            ToggleButton("›").apply { // ‹chevron›; replaced by a real icon in the icon phase
                styleClass += "shell-nav-expand"
                minWidth = Region.USE_PREF_SIZE
                isFocusTraversable = true
                accessibleText = "Expand ${group.title}"
                setOnAction { setExpanded(parentButton, childBox, isSelected) }
            }
        } else {
            null
        }

        val header = HBox(4.0, parentButton).apply {
            alignment = Pos.CENTER_LEFT
            styleClass += "shell-nav-group-row"
            expandToggle?.let { children += it }
        }

        itemsBox.children += header
        itemsBox.children += childBox
        groupUis += GroupUi(group, parentButton, expandToggle, childBox, childButtons)
    }

    private fun childButton(child: NavChild): ToggleButton = ToggleButton(child.label).apply {
        styleClass += "shell-nav-child"
        maxWidth = Double.MAX_VALUE
        alignment = Pos.CENTER_LEFT
        isWrapText = true
        isFocusTraversable = true
        accessibleText = child.label
        setOnAction { navigator.navigateTo(child.route, child.viewHint) }
    }

    private fun setExpanded(parent: ToggleButton, childBox: VBox, expanded: Boolean) {
        childBox.isVisible = expanded
        childBox.isManaged = expanded
        parent.pseudoClassStateChanged(EXPANDED, expanded)
        groupUis.firstOrNull { it.parentButton === parent }?.expandToggle?.let {
            it.isSelected = expanded
            it.text = if (expanded) "˅" else "›" // ˅ / ›
        }
    }

    /** Highlight the group owning [route] (and its matching child), auto-expand it, scroll into view. */
    private fun highlightActive(route: ShellRoute) {
        val activeGroup = NavTree.groupFor(route)
        var activeNode: Node? = null
        groupUis.forEach { ui ->
            val isActiveGroup = ui.group === activeGroup
            // The active group's parent is always marked (active-parent indication), and its matching
            // child is marked too (active-child indication) — both highlight simultaneously.
            ui.parentButton.isSelected = isActiveGroup
            ui.parentButton.pseudoClassStateChanged(ACTIVE, isActiveGroup)
            if (isActiveGroup) {
                if (ui.group.hasChildren) setExpanded(ui.parentButton, ui.childBox, true)
                activeNode = ui.parentButton
            }
            ui.childButtons.forEach { (child, button) ->
                val isActiveChild = isActiveGroup && child.route == route
                button.isSelected = isActiveChild
                if (isActiveChild && activeGroup?.children?.firstOrNull { it.route == route } === child) {
                    activeNode = button
                }
            }
        }
        activeNode?.let { scrollIntoView(it) }
    }

    private fun scrollIntoView(node: Node) {
        Platform.runLater {
            val content = scroll.content ?: return@runLater
            val viewportH = scroll.viewportBounds.height
            val contentH = content.boundsInLocal.height
            if (contentH <= viewportH) return@runLater
            val bounds = node.localToScene(node.boundsInLocal) ?: return@runLater
            val inContent = content.sceneToLocal(bounds) ?: return@runLater
            val currentTop = scroll.vvalue * (contentH - viewportH)
            val newTop = when {
                inContent.minY < currentTop -> inContent.minY
                inContent.maxY > currentTop + viewportH -> inContent.maxY - viewportH
                else -> return@runLater
            }
            scroll.vvalue = (newTop / (contentH - viewportH)).coerceIn(0.0, 1.0)
        }
    }

    fun dispose() {
        navigator.removeListener(routeListener)
    }

    private companion object {
        val ACTIVE = javafx.css.PseudoClass.getPseudoClass("active-group")
        val EXPANDED = javafx.css.PseudoClass.getPseudoClass("expanded")
    }
}
