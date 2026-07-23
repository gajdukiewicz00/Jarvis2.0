package org.jarvis.desktop.features.planner

import org.jarvis.desktop.features.planner.PlannerReadModel.TodoTask
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/**
 * Deterministic [TodoTask] fixtures for the planner large-data tests (unit, perf,
 * E2E and snapshot). Everything is expressed relative to [REFERENCE_INSTANT] so a
 * test can pin a [java.time.Clock] to the same instant and reason exactly about
 * the Today / Upcoming / overdue lenses.
 *
 * The generator deliberately spreads tasks across every dimension the redesign has
 * to survive: mixed priorities, open / done / cancelled statuses, no-due /
 * overdue / due-today / future dates, tagged and untagged rows, and both recurring
 * templates and generated occurrences. [longRu] / [longPl] swap in very long
 * Russian / Polish titles to exercise ellipsis + tooltip behaviour.
 */
object PlannerFixtures {

    val REFERENCE_ZONE: ZoneId = ZoneId.of("UTC")
    val REFERENCE_INSTANT: Instant = Instant.parse("2026-01-15T12:00:00Z")
    val REFERENCE_DATE: LocalDate = REFERENCE_INSTANT.atZone(REFERENCE_ZONE).toLocalDate()

    private const val LONG_RU =
        "Подготовить подробный ежеквартальный финансовый отчёт для совета директоров, " +
            "налоговой службы и внешних аудиторов до конца отчётного периода"
    private const val LONG_PL =
        "Przygotować szczegółowy kwartalny raport finansowy dla zarządu, urzędu skarbowego " +
            "oraz audytorów zewnętrznych przed końcem okresu rozliczeniowego"

    private val PRIORITIES = listOf("LOW", "MEDIUM", "HIGH", "URGENT")
    private val TAG_POOL = listOf("work", "home", "finance", "urgent", "health", "errands", "study")

    fun tasks(n: Int, longRu: Boolean = false, longPl: Boolean = false): List<TodoTask> =
        (0 until n).map { i -> task(i, longRu, longPl) }

    fun task(
        i: Int,
        longRu: Boolean = false,
        longPl: Boolean = false,
    ): TodoTask {
        val priority = PRIORITIES[i % PRIORITIES.size]
        val status = when (i % 10) {
            8 -> "DONE"
            9 -> "CANCELLED"
            else -> "TODO"
        }
        val due: Instant? = when (i % 4) {
            0 -> null
            1 -> REFERENCE_INSTANT.minus(2, ChronoUnit.DAYS)                 // overdue
            2 -> REFERENCE_INSTANT                                            // due today
            else -> REFERENCE_INSTANT.plus((i % 30 + 1).toLong(), ChronoUnit.DAYS) // future
        }
        val title = when {
            longRu -> "$LONG_RU #${i + 1}"
            longPl -> "$LONG_PL #${i + 1}"
            else -> "Task ${i + 1}"
        }
        val tags = if (i % 3 == 0) listOf(TAG_POOL[i % TAG_POOL.size]) else emptyList()
        val isTemplate = i % 7 == 0
        val isOccurrence = !isTemplate && i % 11 == 0
        return TodoTask(
            id = (i + 1).toLong(),
            title = title,
            description = if (i % 5 == 0) "Details for task ${i + 1}" else null,
            priority = priority,
            status = status,
            dueDate = due,
            tags = tags,
            recurrenceRule = if (isTemplate) "WEEKLY" else null,
            recurrenceSourceTaskId = if (isOccurrence) i.toLong() else null,
        )
    }
}
