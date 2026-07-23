package org.jarvis.desktop.features.planner

import org.jarvis.desktop.features.planner.PlannerReadModel.TodoTask
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * Unit coverage for the pure [PlannerFilter] — every lens, the search/priority/tag
 * filters, sorting, empty input, long localized titles and 1,000-row scale, all
 * with a pinned "today" so the date-relative views are deterministic.
 */
class PlannerFilterTest {

    private val zone: ZoneId = ZoneId.of("UTC")
    private val today: LocalDate = LocalDate.of(2026, 1, 15)

    private fun instantOn(date: LocalDate): Instant = date.atStartOfDay(zone).toInstant()

    private fun task(
        id: Long,
        title: String,
        priority: String = "MEDIUM",
        status: String = "TODO",
        due: LocalDate? = null,
        description: String? = null,
        tags: List<String> = emptyList(),
        recurrenceRule: String? = null,
        recurrenceSourceTaskId: Long? = null,
    ): TodoTask = TodoTask(
        id = id,
        title = title,
        description = description,
        priority = priority,
        status = status,
        dueDate = due?.let(::instantOn),
        tags = tags,
        recurrenceRule = recurrenceRule,
        recurrenceSourceTaskId = recurrenceSourceTaskId,
    )

    private fun apply(
        tasks: List<TodoTask>,
        view: PlannerViewMode,
        query: String = "",
        priority: String? = null,
        tag: String? = null,
    ): List<TodoTask> = PlannerFilter.apply(tasks, view, query, priority, tag, today, zone)

    @Test
    fun `today shows open tasks due today or overdue and hides the rest`() {
        val dueToday = task(1, "Due today", due = today)
        val overdue = task(2, "Overdue", due = today.minusDays(3))
        val future = task(3, "Future", due = today.plusDays(2))
        val noDue = task(4, "No due")
        val doneToday = task(5, "Done today", status = "DONE", due = today)
        val cancelledOverdue = task(6, "Cancelled", status = "CANCELLED", due = today.minusDays(1))

        val result = apply(listOf(dueToday, overdue, future, noDue, doneToday, cancelledOverdue), PlannerViewMode.TODAY)

        assertEquals(listOf(2L, 1L), result.map { it.id }, "overdue sorts before due-today, both included; others excluded")
    }

    @Test
    fun `focus returns open tasks ranked by priority and is bounded`() {
        val tasks = (1..10).map { task(it.toLong(), "T$it", priority = "LOW") } +
            task(100, "Urgent", priority = "URGENT") +
            task(101, "High", priority = "HIGH")

        val result = apply(tasks, PlannerViewMode.FOCUS)

        assertEquals(PlannerFilter.FOCUS_LIMIT, result.size, "focus is capped at FOCUS_LIMIT")
        assertEquals("URGENT", result.first().priority, "highest priority first")
        assertEquals("HIGH", result[1].priority, "then HIGH")
        assertTrue(result.all { PlannerFilter.isOpen(it) }, "focus only contains open tasks")
    }

    @Test
    fun `upcoming shows only future-due open tasks sorted ascending`() {
        val tasks = listOf(
            task(1, "In three days", due = today.plusDays(3)),
            task(2, "Tomorrow", due = today.plusDays(1)),
            task(3, "In two days", due = today.plusDays(2)),
            task(4, "Today", due = today),
            task(5, "No due"),
            task(6, "Future done", status = "DONE", due = today.plusDays(1)),
        )

        val result = apply(tasks, PlannerViewMode.UPCOMING)

        assertEquals(listOf(2L, 3L, 1L), result.map { it.id }, "only future-due open tasks, earliest first")
    }

    @Test
    fun `all shows everything including cancelled and done`() {
        val tasks = listOf(
            task(1, "Open"),
            task(2, "Done", status = "DONE"),
            task(3, "Cancelled", status = "CANCELLED"),
        )

        assertEquals(3, apply(tasks, PlannerViewMode.ALL).size)
    }

    @Test
    fun `completed shows only done tasks`() {
        val tasks = listOf(
            task(1, "Open"),
            task(2, "Done", status = "DONE"),
            task(3, "Cancelled", status = "CANCELLED"),
            task(4, "Skipped", status = "SKIPPED"),
        )

        val result = apply(tasks, PlannerViewMode.COMPLETED)

        assertEquals(listOf(2L), result.map { it.id })
    }

    @Test
    fun `empty input yields empty output for every view`() {
        PlannerViewMode.values().forEach { view ->
            assertTrue(apply(emptyList(), view).isEmpty(), "view $view over no tasks is empty")
        }
    }

    @Test
    fun `search matches title description and tags case-insensitively`() {
        val tasks = listOf(
            task(1, "Buy MILK"),
            task(2, "Groceries", description = "remember the milk carton"),
            task(3, "Chores", tags = listOf("Milk-run")),
            task(4, "Unrelated"),
        )

        val result = apply(tasks, PlannerViewMode.ALL, query = "milk")

        assertEquals(setOf(1L, 2L, 3L), result.map { it.id }.toSet())
    }

    @Test
    fun `priority and tag filters narrow results`() {
        val tasks = listOf(
            task(1, "A", priority = "HIGH", tags = listOf("work")),
            task(2, "B", priority = "LOW", tags = listOf("work")),
            task(3, "C", priority = "HIGH", tags = listOf("home")),
        )

        assertEquals(setOf(1L, 3L), apply(tasks, PlannerViewMode.ALL, priority = "HIGH").map { it.id }.toSet())
        assertEquals(setOf(1L, 2L), apply(tasks, PlannerViewMode.ALL, tag = "work").map { it.id }.toSet())
        assertEquals(listOf(1L), apply(tasks, PlannerViewMode.ALL, priority = "high", tag = "WORK").map { it.id })
    }

    @Test
    fun `default sort is open-first then nulls-last by due then title`() {
        val tasks = listOf(
            task(1, "Zeta open no due"),
            task(2, "Alpha open no due"),
            task(3, "Open due soon", due = today.plusDays(1)),
            task(4, "Done", status = "DONE"),
        )

        val result = apply(tasks, PlannerViewMode.ALL)

        assertEquals(listOf(3L, 2L, 1L, 4L), result.map { it.id }, "due open first, then no-due open by title, done last")
    }

    @Test
    fun `overdue helper only flags open past-due tasks`() {
        assertTrue(PlannerFilter.isOverdue(task(1, "x", due = today.minusDays(1)), today, zone))
        assertFalse(PlannerFilter.isOverdue(task(2, "x", due = today), today, zone))
        assertFalse(
            PlannerFilter.isOverdue(task(3, "x", status = "DONE", due = today.minusDays(5)), today, zone),
            "a completed past-due task is not overdue",
        )
    }

    @Test
    fun `recurring templates and occurrences are filtered by their status like any task`() {
        val template = task(1, "Weekly review", status = "TODO", due = today, recurrenceRule = "WEEKLY")
        val occurrence = task(2, "Standup", status = "TODO", due = today, recurrenceSourceTaskId = 1)
        val doneOccurrence = task(3, "Old standup", status = "DONE", recurrenceSourceTaskId = 1)

        val todayResult = apply(listOf(template, occurrence, doneOccurrence), PlannerViewMode.TODAY)
        assertEquals(setOf(1L, 2L), todayResult.map { it.id }.toSet())
        assertTrue(template.isRecurringTemplate)
        assertTrue(occurrence.isRecurringOccurrence)
        assertEquals(listOf(3L), apply(listOf(template, occurrence, doneOccurrence), PlannerViewMode.COMPLETED).map { it.id })
    }

    @Test
    fun `long russian and polish titles are searchable and present`() {
        val ru = PlannerFixtures.task(0, longRu = true)
        val pl = PlannerFixtures.task(1, longPl = true)
        val tasks = listOf(ru, pl)

        assertTrue(apply(tasks, PlannerViewMode.ALL, query = "отчёт").any { it.id == ru.id }, "RU title searchable")
        assertTrue(apply(tasks, PlannerViewMode.ALL, query = "raport").any { it.id == pl.id }, "PL title searchable")
    }

    @Test
    fun `scales to a thousand tasks with consistent view partitioning`() {
        val tasks = PlannerFixtures.tasks(1000)
        val fixedToday = PlannerFixtures.REFERENCE_DATE
        val fixedZone = PlannerFixtures.REFERENCE_ZONE

        val all = PlannerFilter.apply(tasks, PlannerViewMode.ALL, "", null, null, fixedToday, fixedZone)
        val completed = PlannerFilter.apply(tasks, PlannerViewMode.COMPLETED, "", null, null, fixedToday, fixedZone)

        assertEquals(1000, all.size)
        assertEquals(tasks.count { it.status == "DONE" }, completed.size)
        assertTrue(completed.all { it.status == "DONE" })
        assertTrue(
            PlannerFilter.apply(tasks, PlannerViewMode.FOCUS, "", null, null, fixedToday, fixedZone).size
                <= PlannerFilter.FOCUS_LIMIT,
        )
    }
}
