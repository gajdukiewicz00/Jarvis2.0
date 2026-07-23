package org.jarvis.desktop.e2e.accessibility

import javafx.scene.control.Label
import javafx.scene.control.TextField
import org.jarvis.desktop.api.ApiClient
import org.jarvis.desktop.config.ConfigSource
import org.jarvis.desktop.config.ResolvedDesktopConfig
import org.jarvis.desktop.e2e.E2eFx
import org.jarvis.desktop.features.controlcenter.ControlCenterView
import org.jarvis.desktop.features.home.HomeSnapshot
import org.jarvis.desktop.features.home.Section
import org.jarvis.desktop.features.home.TaskLine
import org.jarvis.desktop.features.home.TasksData
import org.jarvis.desktop.runtime.DesktopRuntimeMonitor
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import java.util.Locale

/** Accessibility regression coverage for [ControlCenterView]'s "Ask Jarvis" input and task rows. */
class ControlCenterAccessibilityE2eTest {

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
                apiGatewayReason = "control center accessibility test",
                usesManualEndpointOverride = true
            )
        }
    )

    private fun rendered(snapshot: HomeSnapshot): ControlCenterView = E2eFx.onFx {
        ControlCenterView(onNavigate = {}, apiClient = deadClient(), runtimeMonitor = DesktopRuntimeMonitor())
            .also { it.render(snapshot) }
    }

    @Test
    fun `the Ask Jarvis title is wired as labelFor the prompt field`() {
        assumeTrue(E2eFx.toolkitAvailable(), "JavaFX toolkit unavailable")
        val view = rendered(HomeSnapshot.loading())
        E2eFx.onFx {
            val promptField = E2eFx.findAll<TextField>(view)
                .first { it.promptText?.startsWith("Ask Jarvis") == true }
            val titleLabel = E2eFx.findAll<Label>(view).first { it.text == "Ask Jarvis" }
            assertTrue(titleLabel.labelFor === promptField, "'Ask Jarvis' title should be labelFor the prompt field")
            assertTrue(!promptField.accessibleText.isNullOrBlank(), "prompt field should also carry a fallback name")
        }
    }

    @Test
    fun `a recurring task's glyph-only marker has an accessible name`() {
        assumeTrue(E2eFx.toolkitAvailable(), "JavaFX toolkit unavailable")
        val snapshot = HomeSnapshot.loading().copy(
            nextTasks = Section.Ready(
                TasksData(
                    openCount = 1,
                    doneCount = 0,
                    soonest = listOf(TaskLine(title = "Water the plants", priority = "LOW", due = "Today", recurring = true))
                )
            )
        )
        val view = rendered(snapshot)
        E2eFx.onFx {
            val recurringGlyph = E2eFx.findAll<Label>(view).firstOrNull { it.text == "↻" }
            assertTrue(recurringGlyph != null, "recurring task should render its glyph marker")
            assertTrue(
                recurringGlyph!!.accessibleText == "Recurring",
                "a bare glyph must carry an accessible name a screen reader can announce"
            )
        }
    }
}
