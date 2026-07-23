package org.jarvis.desktop.e2e.voicetab

import javafx.scene.Node
import javafx.scene.control.Button
import javafx.scene.control.Label
import javafx.scene.control.ScrollPane
import javafx.scene.control.TitledPane
import javafx.scene.layout.BorderPane
import org.jarvis.desktop.api.ApiClient
import org.jarvis.desktop.config.ConfigSource
import org.jarvis.desktop.config.ResolvedDesktopConfig
import org.jarvis.desktop.e2e.E2eFx
import org.jarvis.desktop.model.VoiceState
import org.jarvis.desktop.runtime.DesktopRuntimeMonitor
import org.jarvis.desktop.ui.tabs.VoiceTab
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.Locale

/**
 * Headless JavaFX coverage for the Wave-2a Voice tab layout restructure — the fix
 * for the user's #1 pain: primary voice controls scrolling off-screen behind a
 * growing transcript.
 *
 * The tab's own content is now a [BorderPane]:
 *  - TOP (fixed): current state, active wake phrase, mic summary, and the PRIMARY
 *    actions — Manual Talk, Always Listening, Stop/Cancel.
 *  - CENTER (the ONLY scrolling region): a [ScrollPane] with the transcript/response.
 *  - BOTTOM (collapsed by default): a [TitledPane] with advanced diagnostics.
 *
 * These tests assert the STRUCTURE that guarantees the sticky-primary behaviour:
 * the primary controls live in the fixed top region and are NOT descendants of the
 * scrolling transcript region, and expanding the diagnostics disclosure does not
 * move them. A third test drives the tab's public control service and asserts the
 * friendly state label updates and never leaks a raw enum. A fourth pins the pure
 * near-bottom auto-scroll rule.
 *
 * SAFETY: identical constraints to the sibling voice-tab tests — the tab is pointed
 * at a dead endpoint (127.0.0.1:1); we NEVER fire "Start Always Listening"
 * (Alert.showAndWait) or the push-to-talk press (real microphone). Structural
 * assertions only fire real, non-modal, non-hardware controls (the diagnostics
 * disclosure). `cleanup()` runs in a finally so the WS reconnect churn cannot leak.
 */
class VoiceTabLayoutE2eTest {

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
                apiGatewayReason = "voice tab layout test",
                usesManualEndpointOverride = true
            )
        }
    )

    private fun buildTab(): VoiceTab =
        E2eFx.onFx { VoiceTab(deadApiClient(), DesktopRuntimeMonitor()) }

    private fun borderOf(tab: VoiceTab): BorderPane =
        E2eFx.onFx { requireNotNull(tab.tab.content) { "VoiceTab content was not built" } as BorderPane }

    /** The three primary-action controls, matched by their stable, unique labels. */
    private fun primaryActions(root: Node): List<Button> {
        val manualTalk = E2eFx.findAll<Button>(root)
            .first { (it.text ?: "").let { t -> t.contains("Manual Talk") || t.contains("Recording") } }
        val alwaysListening = E2eFx.findAll<Button>(root)
            .first { it.text?.contains("Always Listening") == true }
        val stopCancel = E2eFx.findAll<Button>(root)
            .first { it.text == "Stop / Cancel" }
        return listOf(manualTalk, alwaysListening, stopCancel)
    }

    /** The friendly current-state pill (the only Label carrying the shell-status-pill class). */
    private fun statusPill(root: Node): Label =
        E2eFx.findAll<Label>(root).first { "shell-status-pill" in it.styleClass }

    /** Assert the primary controls are inside [top] and NOT inside the scrolling [center]. */
    private fun assertPrimariesFixedNotScrolling(root: Node, top: Node, center: Node) {
        val inTop = E2eFx.allNodes(top).toList()
        val inCenter = E2eFx.allNodes(center).toList()
        for (btn in primaryActions(root)) {
            assertTrue(inTop.any { it === btn }, "'${btn.text}' must be in the fixed top region")
            assertFalse(
                inCenter.any { it === btn },
                "'${btn.text}' must NOT be a descendant of the scrolling transcript region"
            )
        }
    }

    @Test
    fun `primary controls live in the fixed top region and never in the scrolling transcript`() {
        val tab = buildTab()
        try {
            val border = borderOf(tab)
            E2eFx.onFx {
                val top = requireNotNull(border.top) { "top region present" }
                val center = requireNotNull(border.center) { "center region present" }
                assertTrue(center is ScrollPane, "the center is the scrolling transcript ScrollPane")
                assertPrimariesFixedNotScrolling(border, top, center)
            }
        } finally {
            E2eFx.onFx { tab.cleanup() }
        }
    }

    @Test
    fun `expanding the diagnostics disclosure does not move the primary controls`() {
        val tab = buildTab()
        try {
            val border = borderOf(tab)
            E2eFx.onFx {
                val diagnostics = requireNotNull(E2eFx.find<TitledPane>(border)) { "diagnostics disclosure present" }
                // Collapsed by default so it never pushes the primary controls away.
                assertFalse(diagnostics.isExpanded, "advanced diagnostics start collapsed")

                val top = requireNotNull(border.top)
                val center = requireNotNull(border.center)
                assertPrimariesFixedNotScrolling(border, top, center)

                // Expanding it must not relocate the primary controls out of the fixed top.
                diagnostics.isExpanded = true
                assertPrimariesFixedNotScrolling(border, requireNotNull(border.top), requireNotNull(border.center))
            }
        } finally {
            E2eFx.onFx { tab.cleanup() }
        }
    }

    @Test
    fun `friendly state label updates on state change and never shows a raw enum`() {
        val tab = buildTab()
        try {
            val border = borderOf(tab)
            val pill = E2eFx.onFx { statusPill(border) }

            // Quiesce the WS reconnect loop, then settle on a friendly "disconnected" headline.
            E2eFx.onFx { tab.cleanup() }
            E2eFx.waitForFx(description = "friendly disconnected headline") {
                tab.voiceControlService.onConnectionStateChanged("DISCONNECTED")
                tab.voiceControlService.onSessionStateChanged(VoiceState.IDLE, null)
                pill.text?.contains("disconnected", ignoreCase = true) == true
            }
            E2eFx.onFx { assertNoRawEnum(pill.text) }

            // Drive a distinct runtime state → the label must change to a NEW friendly headline.
            // Re-asserted each poll so the bounded reconnect churn cannot hold a stale error.
            E2eFx.waitForFx(description = "friendly microphone-unavailable headline") {
                tab.voiceControlService.onError("Microphone unavailable for capture")
                pill.text?.contains("Microphone unavailable", ignoreCase = true) == true
            }
            E2eFx.onFx {
                assertNoRawEnum(pill.text)
                assertFalse(
                    pill.text?.contains("disconnected", ignoreCase = true) == true,
                    "the friendly state label updated away from the disconnected headline"
                )
            }
        } finally {
            E2eFx.onFx { tab.cleanup() }
        }
    }

    @Test
    fun `Manual Talk button has keyboard press-and-release handlers wired (not mouse-only)`() {
        // Structural check ONLY — deliberately does not FIRE the handlers, for the same
        // "never touch real audio hardware" reason this suite never fires the mouse press
        // either (see the class doc). Before this fix, Enter/Space on a focused "Manual
        // Talk" button silently did nothing (only setOnMousePressed/setOnMouseReleased
        // existed), which fails WCAG 2.1.1 Keyboard for a press-and-hold control.
        val tab = buildTab()
        try {
            val border = borderOf(tab)
            E2eFx.onFx {
                val manualTalk = primaryActions(border)[0]
                assertTrue(manualTalk.onKeyPressed != null, "Enter/Space press handler must be wired")
                assertTrue(manualTalk.onKeyReleased != null, "Enter/Space release handler must be wired")
                assertTrue(
                    !manualTalk.accessibleHelp.isNullOrBlank(),
                    "accessibleHelp should explain the press-and-hold gesture for AT users"
                )
            }
        } finally {
            E2eFx.onFx { tab.cleanup() }
        }
    }

    @Test
    fun `transcript auto-follows only when the user is near the bottom`() {
        assertTrue(VoiceTab.shouldFollowTranscript(1.0), "at the very bottom -> follow")
        assertTrue(VoiceTab.shouldFollowTranscript(0.95), "near the bottom -> follow")
        assertFalse(VoiceTab.shouldFollowTranscript(0.5), "scrolled to the middle -> keep position")
        assertFalse(VoiceTab.shouldFollowTranscript(0.0), "scrolled to the top -> keep position")
    }

    /** Raw session/connection enum names must never surface in the friendly primary UX. */
    private fun assertNoRawEnum(text: String?) {
        val value = text.orEmpty()
        val rawTokens = VoiceState.entries.map { it.name } +
            listOf("CONNECTED", "DISCONNECTED", "CONNECTING", "RECONNECTING", "FAILED")
        for (token in rawTokens) {
            assertFalse(
                value.contains(token),
                "friendly state label must not contain the raw enum '$token' (was: '$value')"
            )
        }
    }
}
