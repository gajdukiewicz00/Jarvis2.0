package org.jarvis.desktop.features.planner

import org.jarvis.desktop.features.planner.PlannerReadModel.TodoTask
import java.time.LocalDate
import java.time.ZoneId

/**
 * The daily-use lenses over a planner snapshot. Each is a pure, client-side
 * projection of the full task list the backend returns (there is no server-side
 * paging/filter/search), so switching views never touches the network.
 */
enum class PlannerViewMode(val label: String) {
    /** Open tasks due today or already overdue — the "what needs doing now" list. */
    TODAY("Today"),

    /** A bounded set of the most important open tasks, ranked by priority then due date. */
    FOCUS("Focus"),

    /** Open tasks with a future due date, in chronological order. */
    UPCOMING("Upcoming"),

    /** Everything, regardless of status. */
    ALL("All"),

    /** Completed (DONE) tasks. */
    COMPLETED("Completed");

    companion object {
        val DEFAULT: PlannerViewMode = TODAY
    }
}

/**
 * Pure, unit-testable filtering + sorting for the planner list. No JavaFX and no
 * I/O, so it can be exercised directly and cheaply even over thousands of tasks.
 *
 * Modelled on [org.jarvis.desktop.palette.CommandPaletteFilter]: a single
 * stateless [apply] entry point that takes the raw task list plus the current UI
 * selections and returns the exact list the virtualized [javafx.scene.control.ListView]
 * should show.
 */
object PlannerFilter {

    /** Upper bound on the Focus lens so it stays a short, actionable set. */
    const val FOCUS_LIMIT = 7

    private const val DONE = "DONE"
    private const val CANCELLED = "CANCELLED"

    /** Highest-priority first. Anything unrecognized sorts after the known levels. */
    private val PRIORITY_ORDER = listOf("URGENT", "HIGH", "MEDIUM", "LOW")

    /** A task the user can still act on (not completed, not cancelled). */
    fun isOpen(task: TodoTask): Boolean = task.status != DONE && task.status != CANCELLED

    /** Rank where 0 is the most urgent; used for the Focus ordering. */
    fun priorityRank(priority: String): Int =
        PRIORITY_ORDER.indexOf(priority.uppercase()).let { if (it < 0) PRIORITY_ORDER.size else it }

    /** The task's due date in [zone], or null when it has no due date. */
    fun dueLocalDate(task: TodoTask, zone: ZoneId): LocalDate? =
        task.dueDate?.atZone(zone)?.toLocalDate()

    /** An open task whose due date is strictly before [today]. */
    fun isOverdue(task: TodoTask, today: LocalDate, zone: ZoneId): Boolean =
        isOpen(task) && (dueLocalDate(task, zone)?.isBefore(today) == true)

    /**
     * The list to render for [view], after applying the free-text [query], the
     * optional [priorityFilter] (exact level, null = any) and [tagFilter]
     * (null/blank = any), sorted for the chosen lens.
     *
     * [today]/[zone] are injected so callers (and tests) stay deterministic.
     */
    fun apply(
        tasks: List<TodoTask>,
        view: PlannerViewMode,
        query: String,
        priorityFilter: String?,
        tagFilter: String?,
        today: LocalDate = LocalDate.now(),
        zone: ZoneId = ZoneId.systemDefault(),
    ): List<TodoTask> {
        val scoped = tasks.asSequence()
            .filter { matchesView(it, view, today, zone) }
            .filter { matchesQuery(it, query) }
            .filter { priorityFilter.isNullOrBlank() || it.priority.equals(priorityFilter, ignoreCase = true) }
            .filter { tagFilter.isNullOrBlank() || it.tags.any { tag -> tag.equals(tagFilter, ignoreCase = true) } }
            .toList()
        return sortFor(view, scoped, zone)
    }

    private fun matchesView(task: TodoTask, view: PlannerViewMode, today: LocalDate, zone: ZoneId): Boolean =
        when (view) {
            PlannerViewMode.TODAY ->
                isOpen(task) && (dueLocalDate(task, zone) == today || isOverdue(task, today, zone))
            PlannerViewMode.FOCUS -> isOpen(task)
            PlannerViewMode.UPCOMING ->
                isOpen(task) && (dueLocalDate(task, zone)?.isAfter(today) == true)
            PlannerViewMode.ALL -> true
            PlannerViewMode.COMPLETED -> task.status == DONE
        }

    private fun matchesQuery(task: TodoTask, query: String): Boolean {
        val needle = query.trim().lowercase()
        if (needle.isEmpty()) return true
        if (task.title.lowercase().contains(needle)) return true
        if (task.description?.lowercase()?.contains(needle) == true) return true
        return task.tags.any { it.lowercase().contains(needle) }
    }

    private fun sortFor(view: PlannerViewMode, tasks: List<TodoTask>, zone: ZoneId): List<TodoTask> =
        when (view) {
            PlannerViewMode.FOCUS -> tasks.sortedWith(focusComparator()).take(FOCUS_LIMIT)
            else -> tasks.sortedWith(defaultComparator())
        }

    /** Open first, then nulls-last by due date, then title. */
    private fun defaultComparator(): Comparator<TodoTask> =
        compareBy<TodoTask> { !isOpen(it) }
            .thenBy { it.dueDate == null }
            .thenBy { it.dueDate }
            .thenBy { it.title.lowercase() }

    /** Highest priority first, then nulls-last by due date, then title. */
    private fun focusComparator(): Comparator<TodoTask> =
        compareBy<TodoTask> { priorityRank(it.priority) }
            .thenBy { it.dueDate == null }
            .thenBy { it.dueDate }
            .thenBy { it.title.lowercase() }
}
