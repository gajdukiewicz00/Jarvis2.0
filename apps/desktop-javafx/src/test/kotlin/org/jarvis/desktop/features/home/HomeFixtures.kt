package org.jarvis.desktop.features.home

import org.jarvis.desktop.features.status.StatusLevel
import org.jarvis.desktop.runtime.DesktopRuntimeMonitor
import java.time.Instant

/**
 * Deterministic public factory for every dashboard state the view must render.
 *
 * Because [org.jarvis.desktop.features.controlcenter.ControlCenterView.render]
 * is a pure function of a [HomeSnapshot], these fixtures drive the ten required
 * states (loading, normal, no-tasks, no-activity, finance/memory unavailable,
 * partially-degraded services, offline, unauthorized, demo) with zero I/O.
 */
object HomeFixtures {

    private val AT: Instant = Instant.parse("2026-07-23T09:15:00Z")

    fun normal(): HomeSnapshot = HomeSnapshot(
        mode = HomeMode.NORMAL,
        globalState = connectedGlobalState(),
        todaysFocus = Section.Ready(FocusData("Ship the release, then review open PRs.")),
        nextTasks = Section.Ready(
            TasksData(
                openCount = 4,
                doneCount = 2,
                soonest = listOf(
                    TaskLine("Write the release notes", "HIGH", "Today", false),
                    TaskLine("Water the plants", "LOW", "Tomorrow", true),
                    TaskLine("Prepare demo script", "MEDIUM", "3 Aug", false)
                )
            )
        ),
        recentActivity = Section.Ready(
            listOf(
                ActivityLine(
                    "Assistant handled: volume_down",
                    "«сделай тише» resolved to volume down",
                    DesktopRuntimeMonitor.EventSeverity.SUCCESS,
                    DesktopRuntimeMonitor.EventSource.ASSISTANT,
                    AT
                )
            )
        ),
        financeSummary = Section.Ready(FinanceData("2026-07", 842.50, "USD", 17)),
        recentMemory = Section.Ready(
            listOf(
                MemoryLine("Coffee preference", "Prefers a double espresso.", "user_profile", true),
                MemoryLine("Release cadence", "Ships every second Friday.", "project", false)
            )
        ),
        automationState = Section.Ready(AutomationData(enabledCount = 2, totalCount = 4)),
        healthSummary = Section.Ready(
            HealthData(
                healthyCount = 6,
                totalCount = 6,
                down = emptyList(),
                services = listOf(
                    HealthLine("backend-api-gateway", StatusLevel.UP, null),
                    HealthLine("memory-service", StatusLevel.UP, null),
                    HealthLine("planner-service", StatusLevel.PROTECTED, "requires auth"),
                    HealthLine("analytics-service", StatusLevel.UP, null),
                    HealthLine("voice-service", StatusLevel.UP, null),
                    HealthLine("smart-home-service", StatusLevel.UP, null)
                )
            )
        )
    )

    fun loading(): HomeSnapshot = HomeSnapshot.loading()

    fun noTasks(): HomeSnapshot = normal().copy(
        nextTasks = Section.Empty("No open tasks — you're all caught up.")
    )

    fun noRecentActivity(): HomeSnapshot = normal().copy(
        recentActivity = Section.Empty("No assistant activity yet — nothing has happened.")
    )

    fun financeUnavailable(): HomeSnapshot = normal().copy(
        financeSummary = Section.Unavailable("Analytics service unavailable (connection refused).")
    )

    fun memoryUnavailable(): HomeSnapshot = normal().copy(
        recentMemory = Section.Unavailable("Memory service unavailable (connection refused).")
    )

    fun partiallyDegradedServices(): HomeSnapshot = normal().copy(
        healthSummary = Section.Ready(
            HealthData(
                healthyCount = 4,
                totalCount = 6,
                down = listOf("media-service", "voice-service"),
                services = listOf(
                    HealthLine("backend-api-gateway", StatusLevel.UP, null),
                    HealthLine("memory-service", StatusLevel.UP, null),
                    // Reachable but auth-gated — must stay info-tone, never green success.
                    HealthLine("planner-service", StatusLevel.PROTECTED, "HTTP 401 (reachable, requires auth)"),
                    HealthLine("analytics-service", StatusLevel.UP, null),
                    HealthLine("voice-service", StatusLevel.DEGRADED, "HTTP 503"),
                    HealthLine("media-service", StatusLevel.DOWN, "connection refused")
                )
            )
        )
    )

    fun offline(): HomeSnapshot {
        val note = "Jarvis can't reach the backend right now."
        return HomeSnapshot(
            mode = HomeMode.OFFLINE,
            globalState = Section.Ready(
                GlobalState(
                    overall = DesktopRuntimeMonitor.ConnectionState.DISCONNECTED,
                    headline = HomeRuntimeMapper.headline(DesktopRuntimeMonitor.ConnectionState.DISCONNECTED),
                    connections = listOf(
                        ConnectionLine(HomeRuntimeMapper.BACKEND, DesktopRuntimeMonitor.ConnectionState.DISCONNECTED, "unreachable"),
                        ConnectionLine(HomeRuntimeMapper.VOICE, DesktopRuntimeMonitor.ConnectionState.DISCONNECTED, "unreachable"),
                        ConnectionLine(HomeRuntimeMapper.PC_CONTROL, DesktopRuntimeMonitor.ConnectionState.DISCONNECTED, "unreachable")
                    )
                )
            ),
            todaysFocus = Section.Unavailable(note),
            nextTasks = Section.Unavailable(note),
            recentActivity = Section.Empty("No assistant activity yet."),
            financeSummary = Section.Unavailable(note),
            recentMemory = Section.Unavailable(note),
            automationState = Section.Unavailable(note),
            healthSummary = Section.Unavailable(note)
        )
    }

    fun unauthorized(): HomeSnapshot {
        val note = "Sign in to load your dashboard."
        return HomeSnapshot(
            mode = HomeMode.UNAUTHORIZED,
            globalState = Section.Ready(
                GlobalState(
                    overall = DesktopRuntimeMonitor.ConnectionState.UNKNOWN,
                    headline = HomeRuntimeMapper.headline(DesktopRuntimeMonitor.ConnectionState.UNKNOWN),
                    connections = listOf(
                        ConnectionLine(HomeRuntimeMapper.BACKEND, DesktopRuntimeMonitor.ConnectionState.UNKNOWN, "not checked"),
                        ConnectionLine(HomeRuntimeMapper.VOICE, DesktopRuntimeMonitor.ConnectionState.UNKNOWN, "not checked"),
                        ConnectionLine(HomeRuntimeMapper.PC_CONTROL, DesktopRuntimeMonitor.ConnectionState.UNKNOWN, "not checked")
                    )
                )
            ),
            todaysFocus = Section.Unavailable(note),
            nextTasks = Section.Unavailable(note),
            recentActivity = Section.Empty("No assistant activity yet."),
            financeSummary = Section.Unavailable(note),
            recentMemory = Section.Unavailable(note),
            automationState = Section.Unavailable(note),
            healthSummary = Section.Unavailable(note)
        )
    }

    fun demo(): HomeSnapshot = HomeDemoData.snapshot(AT)

    /** All ten required states, keyed by a stable slug for snapshot filenames. */
    fun allStates(): List<Pair<String, HomeSnapshot>> = listOf(
        "01-loading" to loading(),
        "02-normal" to normal(),
        "03-no-tasks" to noTasks(),
        "04-no-activity" to noRecentActivity(),
        "05-finance-unavailable" to financeUnavailable(),
        "06-memory-unavailable" to memoryUnavailable(),
        "07-partial-services" to partiallyDegradedServices(),
        "08-offline" to offline(),
        "09-unauthorized" to unauthorized(),
        "10-demo" to demo()
    )

    private fun connectedGlobalState(): Section.Ready<GlobalState> = Section.Ready(
        GlobalState(
            overall = DesktopRuntimeMonitor.ConnectionState.CONNECTED,
            headline = HomeRuntimeMapper.headline(DesktopRuntimeMonitor.ConnectionState.CONNECTED),
            connections = listOf(
                ConnectionLine(HomeRuntimeMapper.BACKEND, DesktopRuntimeMonitor.ConnectionState.CONNECTED, "healthy"),
                ConnectionLine(HomeRuntimeMapper.VOICE, DesktopRuntimeMonitor.ConnectionState.CONNECTED, "healthy"),
                ConnectionLine(HomeRuntimeMapper.PC_CONTROL, DesktopRuntimeMonitor.ConnectionState.CONNECTED, "healthy")
            )
        )
    )
}
