package org.jarvis.desktop.features.planner

import org.jarvis.desktop.features.planner.PlannerReadModel.Snapshot
import org.jarvis.desktop.features.planner.PlannerReadModel.TodoTask
import java.time.Instant
import java.util.concurrent.atomic.AtomicInteger

/**
 * A thread-safe, in-memory [PlannerTaskService] for item-level UI tests and the
 * offscreen snapshot renderer. Mutations behave like the real backend's
 * non-null merge (a null description / due date keeps the existing value), so the
 * view's optimistic reload path is exercised without a mock HTTP server.
 */
class InMemoryPlannerService(initial: List<TodoTask>) : PlannerTaskService {

    private val lock = Any()
    private val store = ArrayList(initial)
    private var nextId = (initial.maxOfOrNull { it.id } ?: 0L) + 1

    val loadCount = AtomicInteger()
    val createCount = AtomicInteger()

    override fun loadSnapshot(): Snapshot = synchronized(lock) {
        loadCount.incrementAndGet()
        Snapshot(store.toList())
    }

    override fun createTodo(title: String, description: String?, priority: String, dueDate: Instant?): TodoTask =
        synchronized(lock) {
            createCount.incrementAndGet()
            val task = TodoTask(nextId++, title, description, priority, "TODO", dueDate, emptyList(), null, null)
            store += task
            task
        }

    override fun updateTodo(
        id: Long,
        title: String,
        description: String?,
        priority: String,
        dueDate: Instant?,
    ): TodoTask = synchronized(lock) {
        val index = store.indexOfFirst { it.id == id }
        require(index >= 0) { "no task with id $id" }
        val existing = store[index]
        val updated = existing.copy(
            title = title,
            description = description ?: existing.description,
            priority = priority,
            dueDate = dueDate ?: existing.dueDate,
        )
        store[index] = updated
        updated
    }

    override fun deleteTodo(id: Long) = synchronized(lock) {
        store.removeAll { it.id == id }
        Unit
    }

    override fun completeTodo(id: Long): TodoTask = mutateStatus(id, "DONE")

    override fun skipOccurrence(id: Long): TodoTask = mutateStatus(id, "SKIPPED")

    override fun completeOccurrence(id: Long): TodoTask = mutateStatus(id, "DONE")

    override fun generateNextOccurrences(id: Long, count: Int): List<TodoTask> = emptyList()

    private fun mutateStatus(id: Long, status: String): TodoTask = synchronized(lock) {
        val index = store.indexOfFirst { it.id == id }
        require(index >= 0) { "no task with id $id" }
        val updated = store[index].copy(status = status)
        store[index] = updated
        updated
    }
}
