package org.jarvis.desktop.features.home

import org.jarvis.desktop.api.ApiClient
import org.jarvis.desktop.config.ConfigSource
import org.jarvis.desktop.config.ResolvedDesktopConfig
import org.jarvis.desktop.features.status.ServiceStatusReadModel
import org.jarvis.desktop.runtime.DesktopRuntimeMonitor
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.Locale

/**
 * Unit tests for the pure [HomeDashboardLoader.loadBlocking] aggregation — no
 * FX, no live backend. Points every read-model at a dead endpoint (nothing
 * listening on 127.0.0.1:1) so the offline/degraded behaviour is deterministic.
 */
class HomeDashboardLoaderTest {

    private fun deadClient(): ApiClient = ApiClient(
        configProvider = {
            ResolvedDesktopConfig(
                apiGatewayBaseUrl = "http://127.0.0.1:1",
                apiBaseUrl = "http://127.0.0.1:1/api/v1",
                voiceWebSocketUrl = "ws://127.0.0.1:1/ws/voice",
                pcControlWebSocketUrl = "ws://127.0.0.1:1/ws/pc-control",
                locale = Locale.ENGLISH,
                voiceLanguage = "en-US",
                apiGatewaySource = ConfigSource.MANUAL_PERSISTED_SETTINGS,
                apiGatewayReason = "loader test",
                usesManualEndpointOverride = true
            )
        }
    )

    private fun base(backend: DesktopRuntimeMonitor.ConnectionState): HomeSnapshot = HomeSnapshot.loading(
        globalState = Section.Ready(
            GlobalState(
                overall = backend,
                headline = "",
                connections = listOf(ConnectionLine(HomeRuntimeMapper.BACKEND, backend, ""))
            )
        ),
        recentActivity = Section.Empty("none")
    )

    @Test
    fun `demo mode returns clearly-labelled sample data and preserves live sections`() {
        val loader = HomeDashboardLoader(
            apiClient = deadClient(),
            isDemo = { true },
            isAuthenticated = { true },
            runLater = { it.run() }
        )
        val snapshot = loader.loadBlocking(base(DesktopRuntimeMonitor.ConnectionState.CONNECTED))
        assertEquals(HomeMode.DEMO, snapshot.mode)
        val focus = snapshot.todaysFocus
        assertTrue(focus is Section.Ready && focus.data.text.contains(HomeDemoData.MARKER))
        // Live sections come from the passed base, not from demo data.
        assertTrue(snapshot.recentActivity is Section.Empty)
    }

    @Test
    fun `unauthorized user gets sign-in sections and never fake data`() {
        val loader = HomeDashboardLoader(
            apiClient = deadClient(),
            isDemo = { false },
            isAuthenticated = { false },
            runLater = { it.run() }
        )
        val snapshot = loader.loadBlocking(base(DesktopRuntimeMonitor.ConnectionState.UNKNOWN))
        assertEquals(HomeMode.UNAUTHORIZED, snapshot.mode)
        assertTrue(snapshot.nextTasks is Section.Unavailable)
        assertTrue(snapshot.financeSummary is Section.Unavailable)
        assertTrue(snapshot.recentMemory is Section.Unavailable)
    }

    @Test
    fun `dead backend yields OFFLINE with unavailable data sections`() {
        val loader = HomeDashboardLoader(
            apiClient = deadClient(),
            serviceStatusReadModel = ServiceStatusReadModel(baseUrlProvider = { "http://127.0.0.1:1" }),
            isDemo = { false },
            isAuthenticated = { true },
            runLater = { it.run() }
        )
        val snapshot = loader.loadBlocking(base(DesktopRuntimeMonitor.ConnectionState.DISCONNECTED))
        assertEquals(HomeMode.OFFLINE, snapshot.mode)
        assertTrue(snapshot.todaysFocus is Section.Unavailable)
        assertTrue(snapshot.nextTasks is Section.Unavailable)
    }
}
