package org.jarvis.desktop.e2e.accessibility

import javafx.scene.control.ComboBox
import javafx.scene.control.Label
import javafx.scene.control.ListView
import javafx.scene.control.TextField
import javafx.scene.input.KeyCode
import javafx.scene.input.KeyEvent
import org.jarvis.desktop.api.ApiClient
import org.jarvis.desktop.config.ConfigSource
import org.jarvis.desktop.config.ResolvedDesktopConfig
import org.jarvis.desktop.e2e.E2eFx
import org.jarvis.desktop.features.logs.LogBuffer
import org.jarvis.desktop.features.logs.LogsView
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import java.util.Locale

/** Accessibility regression coverage for [LogsView]. */
class LogsAccessibilityE2eTest {

    private fun deadApiClient(): ApiClient = ApiClient(
        configProvider = {
            ResolvedDesktopConfig(
                apiGatewayBaseUrl = "http://127.0.0.1:1",
                apiBaseUrl = "http://127.0.0.1:1/api/v1",
                voiceWebSocketUrl = "ws://127.0.0.1:1/ws/voice",
                pcControlWebSocketUrl = "ws://127.0.0.1:1/ws/pc-control",
                locale = Locale.ENGLISH,
                voiceLanguage = "en-US",
                apiGatewaySource = ConfigSource.MANUAL_PERSISTED_SETTINGS,
                apiGatewayReason = "logs accessibility test",
                usesManualEndpointOverride = true
            )
        }
    )

    private fun buildView(): LogsView = E2eFx.onFx { LogsView(deadApiClient(), LogBuffer()) }

    private fun keyPressed(code: KeyCode, shortcutDown: Boolean): KeyEvent =
        KeyEvent(KeyEvent.KEY_PRESSED, "", "", code, false, shortcutDown, false, false)

    @Test
    fun `search field, level and source combos all have a programmatic name`() {
        assumeTrue(E2eFx.toolkitAvailable(), "JavaFX toolkit unavailable")
        val view = buildView()
        E2eFx.onFx {
            val search = E2eFx.findAll<TextField>(view).first { it.styleClass.contains("logs-search") }
            assertTrue(!search.accessibleText.isNullOrBlank(), "log search field needs an accessible name")

            val combos = E2eFx.findAll<ComboBox<*>>(view)
            assertEquals(2, combos.size, "expected the Level and Source combos")
            val labels = E2eFx.findAll<Label>(view)
            combos.forEach { combo ->
                assertTrue(
                    labels.any { it.labelFor === combo },
                    "Level/Source combo should have a Label wired via labelFor"
                )
            }

            val list = requireNotNull(E2eFx.find<ListView<*>>(view)) { "log list present" }
            assertTrue(!list.accessibleText.isNullOrBlank(), "log list needs an accessible name")
        }
    }

    @Test
    fun `Ctrl+F is consumed by the search shortcut, but plain F is left alone for typing`() {
        assumeTrue(E2eFx.toolkitAvailable(), "JavaFX toolkit unavailable")
        val view = buildView()

        val reachedWithShortcut = E2eFx.onFx {
            var reached = false
            view.addEventHandler(KeyEvent.KEY_PRESSED) { if (it.code == KeyCode.F) reached = true }
            view.fireEvent(keyPressed(KeyCode.F, shortcutDown = true))
            reached
        }
        assertFalse(reachedWithShortcut, "Ctrl+F must be consumed by the search shortcut filter")

        val reachedPlain = E2eFx.onFx {
            var reached = false
            view.addEventHandler(KeyEvent.KEY_PRESSED) { if (it.code == KeyCode.F) reached = true }
            view.fireEvent(keyPressed(KeyCode.F, shortcutDown = false))
            reached
        }
        assertTrue(reachedPlain, "typing a plain 'F' must NOT be swallowed")
    }
}
