package org.jarvis.desktop.features.home

import org.jarvis.desktop.runtime.DesktopRuntimeMonitor

/**
 * Pure mapping from a [DesktopRuntimeMonitor.Snapshot] to the live sections of
 * a [HomeSnapshot] (global Jarvis state + recent assistant activity).
 *
 * Kept separate from both the loader and the view so the same mapping is used
 * by the background loader's `base` snapshot AND by the view's live monitor
 * listener, and so it can be unit-tested without FX.
 */
object HomeRuntimeMapper {
    const val BACKEND = "Backend"
    const val VOICE = "Voice"
    const val PC_CONTROL = "Desktop actions"

    fun globalState(snapshot: DesktopRuntimeMonitor.Snapshot): Section.Ready<GlobalState> {
        val overall = snapshot.overallState()
        val connections = listOf(
            ConnectionLine(BACKEND, snapshot.backend.state, snapshot.backend.detail),
            ConnectionLine(VOICE, snapshot.voice.state, snapshot.voice.detail),
            ConnectionLine(PC_CONTROL, snapshot.pcControl.state, snapshot.pcControl.detail)
        )
        return Section.Ready(GlobalState(overall, headline(overall), connections))
    }

    fun activity(snapshot: DesktopRuntimeMonitor.Snapshot): Section<List<ActivityLine>> {
        val events = snapshot.events
        if (events.isEmpty()) {
            return Section.Empty("No assistant activity yet — use Voice or run a command to populate this feed.")
        }
        return Section.Ready(
            events.map { event ->
                ActivityLine(event.title, event.details, event.severity, event.source, event.timestamp)
            }
        )
    }

    fun headline(state: DesktopRuntimeMonitor.ConnectionState): String = when (state) {
        DesktopRuntimeMonitor.ConnectionState.CONNECTED ->
            "Ready — runtime, voice, and desktop actions are connected."
        DesktopRuntimeMonitor.ConnectionState.CONNECTING ->
            "Starting up — Jarvis is still connecting."
        DesktopRuntimeMonitor.ConnectionState.DEGRADED ->
            "Degraded — Jarvis is reachable, but one channel needs attention."
        DesktopRuntimeMonitor.ConnectionState.DISCONNECTED ->
            "Disconnected — the backend is not currently reachable."
        DesktopRuntimeMonitor.ConnectionState.ERROR ->
            "Attention needed — one or more assistant channels failed."
        DesktopRuntimeMonitor.ConnectionState.UNKNOWN ->
            "Checking Jarvis runtime…"
    }
}
