package org.jarvis.desktop.features.planner

import org.jarvis.desktop.features.planner.PlannerReadModel.Snapshot
import org.jarvis.desktop.features.planner.PlannerReadModel.TodoTask
import java.time.Instant

/**
 * The blocking task operations [PlannerView] drives, expressed as a narrow
 * seam so the view can be pointed at an in-memory fake in tests instead of the
 * network-backed [PlannerReadModel]. Every method is blocking/throwing and must
 * be called off the JavaFX Application Thread.
 *
 * This intentionally exposes only the task-list surface the redesigned planner
 * screen needs; the read model keeps its brief/plan-mode helpers for other
 * callers, but they are out of scope for the daily task list.
 */
interface PlannerTaskService {
    fun loadSnapshot(): Snapshot
    fun createTodo(title: String, description: String?, priority: String, dueDate: Instant?): TodoTask
    fun updateTodo(id: Long, title: String, description: String?, priority: String, dueDate: Instant?): TodoTask
    fun deleteTodo(id: Long)
    fun completeTodo(id: Long): TodoTask
    fun skipOccurrence(id: Long): TodoTask
    fun completeOccurrence(id: Long): TodoTask
    fun generateNextOccurrences(id: Long, count: Int): List<TodoTask>
}

/**
 * Production [PlannerTaskService] that delegates straight to the network-backed
 * [PlannerReadModel]. Keeps [PlannerReadModel] itself untouched (it stays a
 * concrete class used by its own tests) while giving [PlannerView] a swappable
 * dependency.
 */
class PlannerReadModelService(private val readModel: PlannerReadModel) : PlannerTaskService {
    override fun loadSnapshot(): Snapshot = readModel.loadSnapshot()

    override fun createTodo(title: String, description: String?, priority: String, dueDate: Instant?): TodoTask =
        readModel.createTodo(title, description, priority, dueDate)

    override fun updateTodo(
        id: Long,
        title: String,
        description: String?,
        priority: String,
        dueDate: Instant?
    ): TodoTask = readModel.updateTodo(id, title, description, priority, dueDate)

    override fun deleteTodo(id: Long) = readModel.deleteTodo(id)

    override fun completeTodo(id: Long): TodoTask = readModel.completeTodo(id)

    override fun skipOccurrence(id: Long): TodoTask = readModel.skipOccurrence(id)

    override fun completeOccurrence(id: Long): TodoTask = readModel.completeOccurrence(id)

    override fun generateNextOccurrences(id: Long, count: Int): List<TodoTask> =
        readModel.generateNextOccurrences(id, count)
}
