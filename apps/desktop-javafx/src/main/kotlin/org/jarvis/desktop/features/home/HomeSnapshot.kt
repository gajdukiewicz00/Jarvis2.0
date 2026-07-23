package org.jarvis.desktop.features.home

import org.jarvis.desktop.features.status.StatusLevel
import org.jarvis.desktop.runtime.DesktopRuntimeMonitor
import java.time.Instant

/**
 * Explicit per-section state for the Home dashboard.
 *
 * Every section of a [HomeSnapshot] carries one of these four states so the
 * view never has to render a blank region: it always shows a loading skeleton,
 * real data, an honest "nothing here yet" note, or an "unavailable + retry"
 * affordance. Modelling this as a sealed type is what lets [ControlCenterView]
 * expose a *pure* `render(snapshot)` that can be driven from deterministic
 * fixtures (see the 10 required states) without any I/O.
 */
sealed interface Section<out T> {
    /** A background read is still in flight — render a stable skeleton. */
    data object Loading : Section<Nothing>

    /** Real data is available. */
    data class Ready<T>(val data: T) : Section<T>

    /** The read succeeded but there is genuinely nothing to show yet. */
    data class Empty(val note: String) : Section<Nothing>

    /** The read failed (or is gated); render [reason] plus a LOCAL retry action. */
    data class Unavailable(val reason: String) : Section<Nothing>
}

/** Top-level posture of the whole dashboard. Drives the banner + whether real data is shown. */
enum class HomeMode { NORMAL, OFFLINE, UNAUTHORIZED, DEMO }

/** One runtime connection channel (backend / voice / desktop actions). */
data class ConnectionLine(
    val label: String,
    val state: DesktopRuntimeMonitor.ConnectionState,
    val detail: String
)

/** Global Jarvis state — the headline runtime posture plus each channel. */
data class GlobalState(
    val overall: DesktopRuntimeMonitor.ConnectionState,
    val headline: String,
    val connections: List<ConnectionLine>
)

data class FocusData(val text: String)

data class TaskLine(
    val title: String,
    /** One of LOW / MEDIUM / HIGH / URGENT. */
    val priority: String,
    /** Human-friendly due label (e.g. "Today", "Tomorrow", "3 Aug", "Overdue") or null. */
    val due: String?,
    val recurring: Boolean
)

data class TasksData(
    val openCount: Int,
    val doneCount: Int,
    /** The few soonest open tasks. */
    val soonest: List<TaskLine>
)

data class ActivityLine(
    val title: String,
    val details: String,
    val severity: DesktopRuntimeMonitor.EventSeverity,
    val source: DesktopRuntimeMonitor.EventSource,
    val timestamp: Instant
)

data class FinanceData(
    val monthLabel: String,
    val amount: Double,
    val currency: String,
    val count: Int
)

data class MemoryLine(
    val title: String,
    val snippet: String,
    val source: String,
    val pinned: Boolean
)

data class AutomationData(
    val enabledCount: Int,
    val totalCount: Int
)

/** One probed service, mapped to the shared [StatusLevel] vocabulary (PROTECTED preserved). */
data class HealthLine(
    val name: String,
    val level: StatusLevel,
    val detail: String?
)

data class HealthData(
    val healthyCount: Int,
    val totalCount: Int,
    val down: List<String>,
    val services: List<HealthLine>
)

/**
 * Immutable, render-ready snapshot of the entire Home dashboard.
 *
 * Ordered by the PRIMARY -> SECONDARY hierarchy the view renders top to bottom:
 * global state, quick interaction (not data — always present), today's focus,
 * next tasks, recent activity, then the secondary summaries.
 */
data class HomeSnapshot(
    val mode: HomeMode,
    val globalState: Section<GlobalState>,
    val todaysFocus: Section<FocusData>,
    val nextTasks: Section<TasksData>,
    val recentActivity: Section<List<ActivityLine>>,
    val financeSummary: Section<FinanceData>,
    val recentMemory: Section<List<MemoryLine>>,
    val automationState: Section<AutomationData>,
    val healthSummary: Section<HealthData>
) {
    companion object {
        /**
         * First-paint snapshot: data sections loading, live sections seeded from
         * the runtime monitor by the caller (or left [Section.Loading]).
         */
        fun loading(
            globalState: Section<GlobalState> = Section.Loading,
            recentActivity: Section<List<ActivityLine>> = Section.Loading
        ): HomeSnapshot = HomeSnapshot(
            mode = HomeMode.NORMAL,
            globalState = globalState,
            todaysFocus = Section.Loading,
            nextTasks = Section.Loading,
            recentActivity = recentActivity,
            financeSummary = Section.Loading,
            recentMemory = Section.Loading,
            automationState = Section.Loading,
            healthSummary = Section.Loading
        )
    }
}
