package org.jarvis.desktop.features.home

import javafx.application.Platform
import org.jarvis.desktop.api.AccessDeniedException
import org.jarvis.desktop.api.ApiClient
import org.jarvis.desktop.auth.TokenManager
import org.jarvis.desktop.features.analytics.AnalyticsReadModel
import org.jarvis.desktop.features.memory.MemoryReadModel
import org.jarvis.desktop.features.planner.PlannerReadModel
import org.jarvis.desktop.features.smarthome.AutomationsReadModel
import org.jarvis.desktop.features.status.ServiceStatusReadModel
import org.jarvis.desktop.features.status.toStatusLevel
import org.jarvis.desktop.runtime.DesktopRuntimeMonitor
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Aggregates the real read-models behind the Home dashboard OFF the FX thread
 * and hands the resulting immutable [HomeSnapshot] back via [runLater].
 *
 * Every read is defensive: a dead [ApiClient] surfaces as an
 * [Section.Unavailable] (never a crash) and the failure kind is used to pick
 * the top-level [HomeMode] (offline vs unauthorized vs normal). DEMO mode short
 * circuits to clearly-labelled [HomeDemoData]; the test1111 user is preserved.
 *
 * [loadBlocking] is a pure, FX-free function so it can be unit-tested directly;
 * [refresh] wraps it with the house worker/inFlight/runLater pattern.
 */
class HomeDashboardLoader(
    apiClient: ApiClient = ApiClient(),
    private val plannerReadModel: PlannerReadModel = PlannerReadModel(apiClient),
    private val analyticsReadModel: AnalyticsReadModel = AnalyticsReadModel(apiClient),
    private val memoryReadModel: MemoryReadModel = MemoryReadModel(apiClient),
    private val automationsReadModel: AutomationsReadModel = AutomationsReadModel(apiClient),
    private val serviceStatusReadModel: ServiceStatusReadModel = ServiceStatusReadModel(),
    private val isAuthenticated: () -> Boolean = { TokenManager.isAuthenticated() },
    private val isDemo: () -> Boolean = { DemoMode.isActive() },
    private val runLater: (Runnable) -> Unit = Platform::runLater,
    private val maxTasks: Int = 4,
    private val recentMemoryLimit: Int = 5
) {
    private enum class ErrorKind { AUTH, CONNECTION, OTHER }

    private val worker = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "jarvis-desktop-app-home").apply { isDaemon = true }
    }
    private val inFlight = AtomicBoolean(false)

    /**
     * Kick a background aggregation. [base] carries the live sections (global
     * state + recent activity) that [loadBlocking] preserves. On completion
     * [onSnapshot] is invoked via [runLater] (the FX thread by default).
     * Re-entrant calls while one is in flight are dropped.
     */
    fun refresh(base: HomeSnapshot, onSnapshot: (HomeSnapshot) -> Unit) {
        if (!inFlight.compareAndSet(false, true)) return
        worker.execute {
            val result = runCatching { loadBlocking(base) }.getOrDefault(base)
            runLater(
                Runnable {
                    try {
                        onSnapshot(result)
                    } finally {
                        inFlight.set(false)
                    }
                }
            )
        }
    }

    fun shutdown() {
        worker.shutdownNow()
    }

    /** Pure blocking aggregation — no FX. Preserves [base]'s live sections. */
    fun loadBlocking(base: HomeSnapshot): HomeSnapshot {
        if (isDemo()) {
            return HomeDemoData.snapshot().copy(
                globalState = base.globalState,
                recentActivity = base.recentActivity
            )
        }
        if (!isAuthenticated()) {
            return unauthorized(base)
        }

        val errors = LinkedHashSet<ErrorKind>()
        val focus = loadFocus(errors)
        val tasks = loadTasks(errors)
        val finance = loadFinance(errors)
        val memory = loadMemory(errors)
        val automation = loadAutomation(errors)
        val health = loadHealth(errors)

        return HomeSnapshot(
            mode = resolveMode(base, errors),
            globalState = base.globalState,
            todaysFocus = focus,
            nextTasks = tasks,
            recentActivity = base.recentActivity,
            financeSummary = finance,
            recentMemory = memory,
            automationState = automation,
            healthSummary = health
        )
    }

    private fun unauthorized(base: HomeSnapshot): HomeSnapshot {
        val note = "Sign in to load your dashboard."
        return HomeSnapshot(
            mode = HomeMode.UNAUTHORIZED,
            globalState = base.globalState,
            todaysFocus = Section.Unavailable(note),
            nextTasks = Section.Unavailable(note),
            recentActivity = base.recentActivity,
            financeSummary = Section.Unavailable(note),
            recentMemory = Section.Unavailable(note),
            automationState = Section.Unavailable(note),
            healthSummary = Section.Unavailable(note)
        )
    }

    private fun resolveMode(base: HomeSnapshot, errors: Set<ErrorKind>): HomeMode {
        val backendState = when (val gs = base.globalState) {
            is Section.Ready -> gs.data.connections.firstOrNull { it.label == HomeRuntimeMapper.BACKEND }?.state
            else -> null
        }
        val backendDown = backendState == DesktopRuntimeMonitor.ConnectionState.DISCONNECTED ||
            backendState == DesktopRuntimeMonitor.ConnectionState.ERROR
        return when {
            ErrorKind.AUTH in errors -> HomeMode.UNAUTHORIZED
            backendDown || ErrorKind.CONNECTION in errors -> HomeMode.OFFLINE
            else -> HomeMode.NORMAL
        }
    }

    // ---- per-section loads (each degrades to Unavailable, never throws out) ----

    private fun loadFocus(errors: MutableSet<ErrorKind>): Section<FocusData> {
        val result = runCatching { plannerReadModel.loadFocus() }
            .getOrElse { PlannerReadModel.BriefResult.Unavailable(it.message ?: "unavailable") }
        return when (result) {
            is PlannerReadModel.BriefResult.Available ->
                if (result.text.isBlank()) Section.Empty("No focus set for today yet.")
                else Section.Ready(FocusData(result.text))
            is PlannerReadModel.BriefResult.Unavailable -> {
                errors += classifyMessage(result.reason)
                Section.Unavailable(result.reason)
            }
        }
    }

    private fun loadTasks(errors: MutableSet<ErrorKind>): Section<TasksData> =
        runCatching { plannerReadModel.loadSnapshot() }.fold(
            onSuccess = { snap ->
                val open = snap.tasks.filter { it.status != "DONE" && it.status != "CANCELLED" && it.status != "SKIPPED" }
                if (open.isEmpty()) {
                    Section.Empty("No open tasks — you're all caught up.")
                } else {
                    Section.Ready(
                        TasksData(
                            openCount = snap.openCount,
                            doneCount = snap.doneCount,
                            soonest = open.take(maxTasks).map(::toTaskLine)
                        )
                    )
                }
            },
            onFailure = {
                errors += classify(it)
                Section.Unavailable(it.message ?: "Tasks unavailable")
            }
        )

    private fun loadFinance(errors: MutableSet<ErrorKind>): Section<FinanceData> {
        val byMonth = runCatching { analyticsReadModel.refresh().byMonth }
            .getOrElse { AnalyticsReadModel.Result.Unavailable(it.message ?: "unavailable") }
        return when (byMonth) {
            is AnalyticsReadModel.Result.Available -> {
                val points = byMonth.data
                if (points.isEmpty()) {
                    Section.Empty("No expenses recorded yet.")
                } else {
                    val latest = points.last()
                    Section.Ready(FinanceData(latest.label, latest.amount, latest.currency, latest.count))
                }
            }
            is AnalyticsReadModel.Result.Unavailable -> {
                errors += classifyMessage(byMonth.reason)
                Section.Unavailable(byMonth.reason)
            }
        }
    }

    private fun loadMemory(errors: MutableSet<ErrorKind>): Section<List<MemoryLine>> =
        runCatching { memoryReadModel.recentNotes(limit = recentMemoryLimit) }.fold(
            onSuccess = { items ->
                if (items.isEmpty()) {
                    Section.Empty("No memory notes yet.")
                } else {
                    Section.Ready(items.map { MemoryLine(it.title, it.snippet, it.source, it.pinned) })
                }
            },
            onFailure = {
                errors += classify(it)
                Section.Unavailable(it.message ?: "Memory unavailable")
            }
        )

    private fun loadAutomation(errors: MutableSet<ErrorKind>): Section<AutomationData> =
        runCatching { automationsReadModel.loadRules() }.fold(
            onSuccess = { rules ->
                if (rules.isEmpty()) {
                    Section.Empty("No automation rules configured.")
                } else {
                    Section.Ready(AutomationData(rules.count { it.enabled }, rules.size))
                }
            },
            onFailure = {
                errors += classify(it)
                Section.Unavailable(it.message ?: "Automation unavailable")
            }
        )

    private fun loadHealth(errors: MutableSet<ErrorKind>): Section<HealthData> {
        val snap = runCatching { serviceStatusReadModel.refresh() }.getOrElse {
            errors += classify(it)
            return Section.Unavailable(it.message ?: "Health check unavailable")
        }
        if (snap.services.isEmpty()) return Section.Empty("No services probed yet.")
        return Section.Ready(
            HealthData(
                healthyCount = snap.healthyCount,
                totalCount = snap.services.size,
                down = snap.downServices.map { it.name },
                services = snap.services.map { HealthLine(it.name, it.status.toStatusLevel(), it.detail) }
            )
        )
    }

    private fun toTaskLine(task: PlannerReadModel.TodoTask): TaskLine = TaskLine(
        title = task.title,
        priority = task.priority,
        due = task.dueDate?.let(::formatDue),
        recurring = task.isRecurringTemplate || task.isRecurringOccurrence
    )

    private fun formatDue(instant: Instant): String {
        val due = instant.atZone(ZoneId.systemDefault()).toLocalDate()
        val today = LocalDate.now()
        return when {
            due.isEqual(today) -> "Today"
            due.isEqual(today.plusDays(1)) -> "Tomorrow"
            due.isBefore(today) -> "Overdue"
            else -> due.format(DUE_FORMAT)
        }
    }

    private fun classify(t: Throwable): ErrorKind =
        if (t is AccessDeniedException) ErrorKind.AUTH else classifyMessage(t.message)

    private fun classifyMessage(message: String?): ErrorKind {
        val m = message ?: return ErrorKind.OTHER
        return when {
            m.contains("Session expired", true) || m.contains("Unauthorized", true) ||
                m.contains("login again", true) || m.contains("Access denied", true) -> ErrorKind.AUTH
            m.contains("Connection refused", true) || m.contains("not available", true) ||
                m.contains("Connection error", true) || m.contains("Connection timeout", true) ||
                m.contains("Unknown host", true) || m.contains("did not respond", true) -> ErrorKind.CONNECTION
            else -> ErrorKind.OTHER
        }
    }

    private companion object {
        private val DUE_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMM")
    }
}
