package org.jarvis.desktop.features.home

import javafx.scene.layout.FlowPane
import javafx.scene.layout.Region
import kotlin.math.floor
import kotlin.math.max

/**
 * A [FlowPane] that lays its card children out in as many equal-width columns
 * as fit [minColumnWidth], collapsing to a single full-width column at narrow
 * widths so the dashboard never overflows horizontally.
 *
 * Column count is recomputed from a width listener (not fixed) so the grid
 * reflows correctly at 1024x768, on wide desktops, and at 200% scale. Children
 * that are [Region]s have their preferred/maximum width bound to the computed
 * column width; non-region children are left untouched.
 */
class ResponsiveCardGrid(
    private val minColumnWidth: Double = 300.0,
    gap: Double = 16.0
) : FlowPane(gap, gap) {

    // The last column count we sized children for. Re-sizing children only when the COLUMN COUNT
    // changes (not on every width delta) is what prevents an oscillation loop: inside an AS_NEEDED
    // vertical ScrollPane, resizing cards changes content height, which can toggle the scrollbar,
    // which changes our width by ~a scrollbar width, which — if we resized on every delta — would
    // resize the cards again, re-toggling the bar, forever (layout never settles → snapshot hangs).
    private var lastColumns = -1

    init {
        widthProperty().addListener { _, _, width -> relayout(width.toDouble()) }
    }

    private fun relayout(width: Double) {
        if (width <= 0.0) return
        val usable = width - insets.left - insets.right
        if (usable <= 0.0) return
        val columns = max(1, floor((usable + hgap) / (minColumnWidth + hgap)).toInt())
        if (columns == lastColumns) return
        lastColumns = columns
        val columnWidth = (usable - (columns - 1) * hgap) / columns
        children.forEach { child ->
            if (child is Region) {
                child.prefWidth = columnWidth
                child.maxWidth = columnWidth
            }
        }
    }
}
