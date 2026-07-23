package org.jarvis.desktop.features.home

import org.jarvis.desktop.features.status.StatusLevel
import org.jarvis.desktop.runtime.DesktopRuntimeMonitor
import java.time.Instant

/**
 * Clearly-labelled sample data for DEMO mode ([DemoMode]).
 *
 * Every human-visible string is prefixed with [MARKER] so nobody can mistake a
 * demo screen for real account data. This is the ONLY place synthetic data is
 * ever produced for the dashboard; the loader reaches for it only when
 * [DemoMode.isActive] is true.
 */
object HomeDemoData {
    const val MARKER = "Demo data"

    fun snapshot(now: Instant = Instant.now()): HomeSnapshot = HomeSnapshot(
        mode = HomeMode.DEMO,
        globalState = Section.Ready(
            GlobalState(
                overall = DesktopRuntimeMonitor.ConnectionState.CONNECTED,
                headline = "$MARKER — sample runtime; all channels shown as connected.",
                connections = listOf(
                    ConnectionLine(HomeRuntimeMapper.BACKEND, DesktopRuntimeMonitor.ConnectionState.CONNECTED, "$MARKER backend"),
                    ConnectionLine(HomeRuntimeMapper.VOICE, DesktopRuntimeMonitor.ConnectionState.CONNECTED, "$MARKER voice"),
                    ConnectionLine(HomeRuntimeMapper.PC_CONTROL, DesktopRuntimeMonitor.ConnectionState.CONNECTED, "$MARKER desktop actions")
                )
            )
        ),
        todaysFocus = Section.Ready(
            FocusData("$MARKER — Ship the Home dashboard, then review this month's spending.")
        ),
        nextTasks = Section.Ready(
            TasksData(
                openCount = 3,
                doneCount = 5,
                soonest = listOf(
                    TaskLine("$MARKER — Review pull request #1", "HIGH", "Today", false),
                    TaskLine("$MARKER — Buy coffee beans", "MEDIUM", "Tomorrow", true),
                    TaskLine("$MARKER — Plan next sprint", "LOW", null, false)
                )
            )
        ),
        recentActivity = Section.Ready(
            listOf(
                ActivityLine(
                    "$MARKER — Assistant handled: volume_down",
                    "«сделай тише» → volume down",
                    DesktopRuntimeMonitor.EventSeverity.SUCCESS,
                    DesktopRuntimeMonitor.EventSource.ASSISTANT,
                    now
                ),
                ActivityLine(
                    "$MARKER — Voice connected",
                    "voice channel ready",
                    DesktopRuntimeMonitor.EventSeverity.INFO,
                    DesktopRuntimeMonitor.EventSource.VOICE,
                    now
                )
            )
        ),
        financeSummary = Section.Ready(FinanceData("$MARKER 2026-07", 1234.56, "USD", 42)),
        recentMemory = Section.Ready(
            listOf(
                MemoryLine("$MARKER — Espresso preference", "Prefers a double espresso in the morning.", "user_profile", true),
                MemoryLine("$MARKER — Project Jarvis", "Desktop shell uses a unified route registry.", "project", false)
            )
        ),
        automationState = Section.Ready(AutomationData(enabledCount = 2, totalCount = 3)),
        healthSummary = Section.Ready(
            HealthData(
                healthyCount = 5,
                totalCount = 6,
                down = listOf("media-service"),
                services = listOf(
                    HealthLine("backend-api-gateway", StatusLevel.UP, "$MARKER"),
                    HealthLine("memory-service", StatusLevel.UP, "$MARKER"),
                    HealthLine("planner-service", StatusLevel.PROTECTED, "$MARKER — requires auth"),
                    HealthLine("analytics-service", StatusLevel.UP, "$MARKER"),
                    HealthLine("voice-service", StatusLevel.UP, "$MARKER"),
                    HealthLine("media-service", StatusLevel.DOWN, "$MARKER — connection refused")
                )
            )
        )
    )
}
