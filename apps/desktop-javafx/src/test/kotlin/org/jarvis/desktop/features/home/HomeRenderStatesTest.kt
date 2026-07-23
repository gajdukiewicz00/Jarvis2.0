package org.jarvis.desktop.features.home

import javafx.scene.Node
import javafx.scene.control.Button
import javafx.scene.control.Label
import javafx.scene.layout.Region
import org.jarvis.desktop.api.ApiClient
import org.jarvis.desktop.config.ConfigSource
import org.jarvis.desktop.config.ResolvedDesktopConfig
import org.jarvis.desktop.e2e.E2eFx
import org.jarvis.desktop.features.controlcenter.ControlCenterView
import org.jarvis.desktop.runtime.DesktopRuntimeMonitor
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import java.util.Locale

/**
 * Pure render-state coverage for the Home dashboard: each of the ten required
 * [HomeFixtures] states is fed to the pure `render()` and the resulting scene
 * graph is asserted with [E2eFx]. Virtualized cells are invisible headlessly,
 * so these assert on the concrete Labels/Buttons/Regions the view builds.
 */
class HomeRenderStatesTest {

    private val sectionTitles = listOf(
        "Control Center", "Jarvis status", "Ask Jarvis", "Today's focus",
        "Next tasks", "Recent activity", "Spending this month",
        "Recent memory", "Automation", "Service health"
    )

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
                apiGatewayReason = "home render test",
                usesManualEndpointOverride = true
            )
        }
    )

    /** Build the view and render [snapshot] — all on the FX thread, no route activation (no I/O). */
    private fun rendered(snapshot: HomeSnapshot): ControlCenterView = E2eFx.onFx {
        ControlCenterView(
            onNavigate = {},
            apiClient = deadClient(),
            runtimeMonitor = DesktopRuntimeMonitor()
        ).also { it.render(snapshot) }
    }

    private fun retryButtons(root: Node): List<Button> =
        E2eFx.findAll<Button>(root).filter { it.text == "Retry" }

    private fun hasSkeleton(root: Node): Boolean =
        E2eFx.findAll<Region>(root).any { "home-skeleton" in it.styleClass }

    @Test
    fun `every state renders all section titles so nothing is blank`() {
        assumeTrue(E2eFx.toolkitAvailable(), "JavaFX toolkit unavailable")
        HomeFixtures.allStates().forEach { (name, snapshot) ->
            val view = rendered(snapshot)
            E2eFx.onFx {
                sectionTitles.forEach { title ->
                    assertTrue(E2eFx.hasText(view, title), "state '$name' is missing section: $title")
                }
            }
        }
    }

    @Test
    fun `loading state shows stable skeletons`() {
        assumeTrue(E2eFx.toolkitAvailable(), "JavaFX toolkit unavailable")
        val view = rendered(HomeFixtures.loading())
        E2eFx.onFx {
            assertTrue(hasSkeleton(view), "loading state should render skeleton bars")
            assertTrue(retryButtons(view).isEmpty(), "loading state must not show retry buttons")
        }
    }

    @Test
    fun `normal state shows real data and no retry buttons`() {
        assumeTrue(E2eFx.toolkitAvailable(), "JavaFX toolkit unavailable")
        val view = rendered(HomeFixtures.normal())
        E2eFx.onFx {
            assertTrue(E2eFx.hasText(view, "Ship the release"), "focus text should render")
            assertTrue(E2eFx.hasText(view, "Write the release notes"), "a task title should render")
            assertTrue(E2eFx.hasText(view, "USD"), "finance currency should render")
            assertTrue(E2eFx.hasText(view, "2026-07"), "finance month should render")
            assertTrue(E2eFx.hasText(view, "Coffee preference"), "a memory title should render")
            assertFalse(hasSkeleton(view), "normal state should not show skeletons")
            assertTrue(retryButtons(view).isEmpty(), "normal state should have no retry buttons")
        }
    }

    @Test
    fun `no tasks state shows an empty note`() {
        assumeTrue(E2eFx.toolkitAvailable(), "JavaFX toolkit unavailable")
        val view = rendered(HomeFixtures.noTasks())
        E2eFx.onFx { assertTrue(E2eFx.hasText(view, "No open tasks")) }
    }

    @Test
    fun `no recent activity state shows an empty note`() {
        assumeTrue(E2eFx.toolkitAvailable(), "JavaFX toolkit unavailable")
        val view = rendered(HomeFixtures.noRecentActivity())
        E2eFx.onFx { assertTrue(E2eFx.hasText(view, "No assistant activity yet")) }
    }

    @Test
    fun `finance unavailable exposes a retry button and the reason`() {
        assumeTrue(E2eFx.toolkitAvailable(), "JavaFX toolkit unavailable")
        val view = rendered(HomeFixtures.financeUnavailable())
        E2eFx.onFx {
            assertTrue(retryButtons(view).isNotEmpty(), "unavailable finance should expose a retry button")
            assertTrue(E2eFx.hasText(view, "Analytics service unavailable"), "the failure reason should render")
        }
    }

    @Test
    fun `memory unavailable exposes a retry button and the reason`() {
        assumeTrue(E2eFx.toolkitAvailable(), "JavaFX toolkit unavailable")
        val view = rendered(HomeFixtures.memoryUnavailable())
        E2eFx.onFx {
            assertTrue(retryButtons(view).isNotEmpty(), "unavailable memory should expose a retry button")
            assertTrue(E2eFx.hasText(view, "Memory service unavailable"), "the failure reason should render")
        }
    }

    @Test
    fun `partially degraded services keep PROTECTED honest (info tone, not success)`() {
        assumeTrue(E2eFx.toolkitAvailable(), "JavaFX toolkit unavailable")
        val view = rendered(HomeFixtures.partiallyDegradedServices())
        E2eFx.onFx {
            assertTrue(E2eFx.hasText(view, "planner-service"), "the protected service should render")
            assertTrue(E2eFx.hasText(view, "media-service"), "a down service should render")
            val protectedPill = E2eFx.findAll<Label>(view).firstOrNull { it.text == "Protected" }
            assertTrue(protectedPill != null, "a Protected pill should render")
            assertTrue(
                "shell-status-tone-info" in protectedPill!!.styleClass,
                "PROTECTED must use info tone"
            )
            assertFalse(
                "shell-status-tone-success" in protectedPill.styleClass,
                "PROTECTED must never be rendered as green success"
            )
        }
    }

    @Test
    fun `offline state shows an offline banner and retry actions`() {
        assumeTrue(E2eFx.toolkitAvailable(), "JavaFX toolkit unavailable")
        val view = rendered(HomeFixtures.offline())
        E2eFx.onFx {
            assertTrue(E2eFx.hasText(view, "Offline"), "an offline banner should render")
            assertTrue(retryButtons(view).isNotEmpty(), "offline sections should expose retry buttons")
        }
    }

    @Test
    fun `unauthorized state shows a sign-in action and no fake data`() {
        assumeTrue(E2eFx.toolkitAvailable(), "JavaFX toolkit unavailable")
        val view = rendered(HomeFixtures.unauthorized())
        E2eFx.onFx {
            assertTrue(
                E2eFx.findAll<Button>(view).any { it.text == "Sign in" },
                "unauthorized state should present a sign-in call-to-action"
            )
            assertFalse(E2eFx.hasText(view, "Ship the release"), "no real dashboard data may leak while signed out")
        }
    }

    @Test
    fun `demo state shows a clearly-labelled Demo data marker`() {
        assumeTrue(E2eFx.toolkitAvailable(), "JavaFX toolkit unavailable")
        val view = rendered(HomeFixtures.demo())
        E2eFx.onFx { assertTrue(E2eFx.hasText(view, "Demo data"), "demo mode must be clearly labelled") }
    }
}
