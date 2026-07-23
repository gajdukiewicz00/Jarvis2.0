package org.jarvis.desktop.features.planner

import javafx.geometry.Pos
import javafx.scene.control.Label
import javafx.scene.control.ListCell
import javafx.scene.control.OverrunStyle
import javafx.scene.control.Tooltip
import javafx.scene.layout.HBox
import javafx.scene.layout.Priority
import javafx.scene.layout.Region
import javafx.scene.layout.VBox
import org.jarvis.desktop.features.planner.PlannerReadModel.TodoTask
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * A recycled [ListCell] for one planner task. JavaFX virtualizes these — only a
 * bounded number ever exist regardless of list size — so the widget tree is
 * built ONCE here and only its text/state is refreshed in [updateItem].
 *
 * Long Russian / Polish titles are ellipsized (never causing horizontal scroll)
 * with the full text available via a tooltip. State style classes are RESET then
 * re-applied each recycle rather than appended, avoiding the class-accumulation
 * bug the command palette cell has.
 */
class PlannerTaskCell(
    private val dueFormatter: DateTimeFormatter,
    private val zone: ZoneId,
    private val today: () -> LocalDate,
) : ListCell<TodoTask>() {

    private val titleLabel = ellipsized("planner-task-title")
    private val subtitleLabel = ellipsized("planner-task-subtitle")
    private val tagLabel = ellipsized("planner-task-tags")

    private val statusPill = pill()
    private val priorityPill = pill()
    private val recurringPill = pill().apply { text = "Recurring" }
    private val overduePill = pill().apply { text = "Overdue" }

    private val textColumn = VBox(3.0, titleLabel, subtitleLabel, tagLabel).apply {
        HBox.setHgrow(this, Priority.ALWAYS)
        maxWidth = Double.MAX_VALUE
        // The title column absorbs ALL horizontal squeeze (its title ellipsizes); it must be
        // allowed to shrink so the status pills never have to. Without this, a long RU/PL title
        // starves the pill bar and the pills ellipsize to unreadable "…".
        minWidth = 0.0
    }
    // Reserve the pills' natural width so they are never shrunk/ellipsized — status/priority/overdue
    // must stay readable (not color-only) even next to a very long title.
    private val pillBar = HBox(6.0).apply {
        alignment = Pos.CENTER_RIGHT
        minWidth = Region.USE_PREF_SIZE
    }
    private val content = HBox(12.0, textColumn, pillBar).apply {
        alignment = Pos.CENTER_LEFT
        styleClass += "planner-task-cell-content"
    }
    private val cellTooltip = Tooltip().apply { isWrapText = true; maxWidth = 460.0 }

    init {
        styleClass += "planner-task-cell"
        // Cells stretch to the list width so titles have room to ellipsize instead
        // of forcing the ListView into horizontal scroll.
        maxWidth = Double.MAX_VALUE
        prefWidth = 0.0
    }

    override fun updateItem(item: TodoTask?, empty: Boolean) {
        super.updateItem(item, empty)
        resetStateClasses()
        if (empty || item == null) {
            text = null
            graphic = null
            tooltip = null
            accessibleText = null
            return
        }
        text = null
        render(item)
        graphic = content
    }

    /**
     * Test seam: drives [updateItem] directly (same pattern as [PlannerView.renderWith]),
     * since `ListCell.updateItem` is `protected` and cells are not realized without a live
     * skin under headless Monocle. Lets accessibility/rendering tests assert on the cell's
     * text/graphic/accessibleText without standing up a real ListView skin.
     */
    internal fun renderForTest(item: TodoTask?, empty: Boolean = item == null) = updateItem(item, empty)

    private fun render(task: TodoTask) {
        val overdue = PlannerFilter.isOverdue(task, today(), zone)
        titleLabel.text = task.title
        subtitleLabel.text = subtitleFor(task, overdue)

        val hasTags = task.tags.isNotEmpty()
        tagLabel.text = if (hasTags) task.tags.joinToString("  ") { "#$it" } else ""
        tagLabel.isManaged = hasTags
        tagLabel.isVisible = hasTags

        cellTooltip.text = tooltipFor(task)
        tooltip = cellTooltip
        // This cell is graphic-only (text stays null, see updateItem) so, without this, a
        // screen reader announces nothing for the row itself. Reuse the same human-readable
        // summary already built for the tooltip rather than duplicating the formatting.
        accessibleText = cellTooltip.text

        pillBar.children.clear()
        if (task.isRecurringTemplate || task.isRecurringOccurrence) {
            setTone(recurringPill, "shell-status-tone-info")
            pillBar.children += recurringPill
        }
        if (overdue) {
            setTone(overduePill, "shell-status-tone-error")
            pillBar.children += overduePill
        }
        priorityPill.text = task.priority
        setTone(priorityPill, priorityTone(task.priority))
        pillBar.children += priorityPill
        statusPill.text = task.status
        setTone(statusPill, statusTone(task.status))
        pillBar.children += statusPill

        when {
            task.status == "DONE" -> styleClass += "planner-task-done"
            task.status == "CANCELLED" -> styleClass += "planner-task-cancelled"
            overdue -> styleClass += "planner-task-overdue"
        }
    }

    private fun subtitleFor(task: TodoTask, overdue: Boolean): String {
        val due = when {
            task.dueDate == null -> "No due date"
            overdue -> "Overdue · ${dueFormatter.format(task.dueDate)}"
            else -> "Due ${dueFormatter.format(task.dueDate)}"
        }
        val note = task.description?.trim()?.takeIf { it.isNotEmpty() }
        return listOfNotNull(due, note).joinToString("   ·   ")
    }

    private fun tooltipFor(task: TodoTask): String = buildString {
        append(task.title)
        task.description?.trim()?.takeIf { it.isNotEmpty() }?.let { append("\n\n").append(it) }
        append("\n\nPriority ").append(task.priority).append("  ·  Status ").append(task.status)
        task.dueDate?.let { append("\nDue ").append(dueFormatter.format(it)) }
        if (task.tags.isNotEmpty()) append("\nTags: ").append(task.tags.joinToString(", "))
    }

    private fun resetStateClasses() {
        styleClass.removeAll(STATE_CLASSES)
    }

    private companion object {
        private val STATE_CLASSES = listOf("planner-task-done", "planner-task-cancelled", "planner-task-overdue")

        private val TONE_CLASSES = setOf(
            "shell-status-tone-muted",
            "shell-status-tone-info",
            "shell-status-tone-success",
            "shell-status-tone-warning",
            "shell-status-tone-error",
        )

        private fun ellipsized(styleClass: String): Label = Label().apply {
            this.styleClass += styleClass
            textOverrun = OverrunStyle.ELLIPSIS
            maxWidth = Double.MAX_VALUE
        }

        private fun pill(): Label = Label().apply {
            styleClass.addAll("shell-status-pill", "shell-status-tone-muted")
            // Never shrink below the pill's own text — the title is the only thing that ellipsizes.
            minWidth = Region.USE_PREF_SIZE
        }

        private fun setTone(label: Label, tone: String) {
            label.styleClass.removeAll(TONE_CLASSES)
            if (tone !in label.styleClass) label.styleClass += tone
        }

        private fun priorityTone(priority: String): String = when (priority.uppercase()) {
            "URGENT" -> "shell-status-tone-error"
            "HIGH" -> "shell-status-tone-warning"
            "MEDIUM" -> "shell-status-tone-info"
            else -> "shell-status-tone-muted"
        }

        private fun statusTone(status: String): String = when (status.uppercase()) {
            "DONE" -> "shell-status-tone-success"
            "CANCELLED" -> "shell-status-tone-error"
            else -> "shell-status-tone-info"
        }
    }
}
