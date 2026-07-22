package org.jarvis.desktop.e2e.settings

import javafx.scene.Scene
import javafx.scene.control.Button
import javafx.scene.control.CheckBox
import javafx.scene.control.ComboBox
import javafx.scene.control.ScrollPane
import javafx.scene.control.TextField
import javafx.scene.control.TitledPane
import okhttp3.mockwebserver.MockWebServer
import org.jarvis.desktop.e2e.E2eFx
import org.jarvis.desktop.features.settings.SettingsView
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Headless UI E2E for the three-region [SettingsView] layout.
 *
 * These journeys prove the structural guarantees of the
 * [org.jarvis.desktop.components.ScrollableFormPage] /
 * [org.jarvis.desktop.components.StickyActionFooter] composition rather than any
 * backend behaviour, so they run against a DEAD api-gateway (a started
 * [MockWebServer] that is never asked to respond) and never invoke
 * [SettingsView.onRouteActivated] — no network is touched. Where real focus/
 * layout is required, the view is placed in a [Scene] and its skin forced via
 * `applyCss` + `layout`, matching the established E2E convention.
 */
class SettingsLayoutE2eTest {

    private val sceneWidth = 520.0
    private val sceneHeight = 300.0

    /** A dead client: the server is up only so a real ApiClient can be built; no request is expected. */
    private fun deadClientView(): Pair<SettingsView, MockWebServer> {
        val server = MockWebServer().also { it.start() }
        val view = E2eFx.onFx {
            SettingsView(E2eFx.apiClientFor(server), onLogout = {}).also { view ->
                // Root the view directly so the Scene sizes it to a deliberately small
                // window (the 200%-scale "effectively small" case), then build the skin.
                Scene(view, sceneWidth, sceneHeight)
                view.applyCss()
                view.layout()
            }
        }
        return view to server
    }

    private fun bodyScroll(view: SettingsView): ScrollPane =
        E2eFx.findAll<ScrollPane>(view).first { it.styleClass.contains("shell-form-body-scroll") }

    private fun saveButton(view: SettingsView): Button =
        E2eFx.findAll<Button>(view).first { it.text == "Save changes" }

    @Test
    fun `long settings body scrolls while the Save action stays out of the scroll body`() {
        val (view, server) = deadClientView()
        try {
            E2eFx.onFx {
                val body = bodyScroll(view)
                val save = saveButton(view)

                // Save is reachable in the view...
                assertTrue(E2eFx.findAll<Button>(view).any { it === save }, "Save button is reachable in the view")
                // ...but never a descendant of the scroll body — it lives in the fixed footer.
                assertFalse(
                    E2eFx.findAll<Button>(body).any { it === save },
                    "Save must NOT be inside the scroll body (it belongs to the sticky footer)"
                )

                // The body is the scroller: fit-to-width, vertical bar as-needed, no horizontal bar.
                assertTrue(body.isFitToWidth, "body is fit-to-width (helper text wraps, no horizontal clipping)")
                assertSame(ScrollPane.ScrollBarPolicy.AS_NEEDED, body.vbarPolicy, "body scrolls vertically as needed")
                assertSame(ScrollPane.ScrollBarPolicy.NEVER, body.hbarPolicy, "body never scrolls horizontally")

                // The body content is far taller than the small viewport => it genuinely scrolls.
                val contentPrefHeight = body.content.prefHeight(sceneWidth)
                assertTrue(
                    contentPrefHeight > sceneHeight,
                    "settings body ($contentPrefHeight px) is taller than the window ($sceneHeight px) => scrollable"
                )

                // The OUTER view never scrolls (fit-to-height, no vertical bar) so the footer can't scroll off.
                assertTrue(view.isFitToHeight, "outer settings view fits content height (footer stays fixed)")
                assertSame(ScrollPane.ScrollBarPolicy.NEVER, view.vbarPolicy, "outer settings view never shows a scrollbar")
            }
        } finally {
            E2eFx.onFx { view.onShellShutdown() }
            server.shutdown()
        }
    }

    @Test
    fun `saving with an invalid gateway url reveals and focuses the field below the fold`() {
        val (view, server) = deadClientView()
        try {
            val advancedPane = E2eFx.onFx {
                E2eFx.findAll<TitledPane>(view).first { it.styleClass.contains("settings-advanced-pane") }
            }
            val gatewayField = E2eFx.onFx { E2eFx.find<TextField>(view)!! }
            val manualOverride = E2eFx.onFx {
                E2eFx.findAll<CheckBox>(view).first { it.text.contains("Pin API Gateway", ignoreCase = true) }
            }

            // The advanced/technical override controls start collapsed (below the fold).
            E2eFx.onFx { assertFalse(advancedPane.isExpanded, "advanced endpoint pane starts collapsed") }

            // Pin the gateway manually, then blank it out => an invalid, collapsed-away field.
            E2eFx.onFx {
                if (!manualOverride.isSelected) manualOverride.fire()
                gatewayField.text = ""
            }

            // Fire the real footer Save action.
            E2eFx.onFx { saveButton(view).fire() }

            E2eFx.onFx {
                // Validation revealed the collapsed pane...
                assertTrue(advancedPane.isExpanded, "invalid field's pane is expanded (revealed)")
                // ...focused the offending field (scene focus owner, since the stage is never shown)...
                assertSame(gatewayField, view.scene.focusOwner, "the invalid gateway field receives keyboard focus")
                // ...and surfaced an honest validation-error state in the footer.
                assertTrue(E2eFx.hasText(view, "valid API gateway URL"), "footer shows a validation-error message")
                // The invalid save never persisted / never reported success.
                assertFalse(E2eFx.hasText(view, "Settings saved"), "no success state on an invalid save")
            }
        } finally {
            E2eFx.onFx { view.onShellShutdown() }
            server.shutdown()
        }
    }

    @Test
    fun `keyboard focus reaches every form field in the scroll body`() {
        val (view, server) = deadClientView()
        try {
            // Reveal the advanced (collapsed) options so the whole Tab order is laid out.
            E2eFx.onFx {
                E2eFx.findAll<TitledPane>(view).first { it.styleClass.contains("settings-advanced-pane") }.isExpanded = true
                view.applyCss()
                view.layout()
            }

            E2eFx.onFx {
                val body = bodyScroll(view)
                val gatewayField = E2eFx.find<TextField>(view)!!
                val localeCombo = E2eFx.find<ComboBox<*>>(view)!!
                val overrideBox = E2eFx.findAll<CheckBox>(view).first { it.text.contains("Pin API Gateway", ignoreCase = true) }

                // Enable the pinned-URL field so it participates in the Tab order.
                if (!overrideBox.isSelected) overrideBox.fire()

                // Every primary input is Tab-reachable and lives inside the scroll body.
                val inputs = listOf<javafx.scene.Node>(gatewayField, localeCombo, overrideBox)
                inputs.forEach { input ->
                    assertTrue(input.isFocusTraversable, "${input.javaClass.simpleName} is keyboard focus-traversable")
                    assertTrue(
                        E2eFx.allNodes(body).any { it === input },
                        "${input.javaClass.simpleName} is reachable inside the scroll body"
                    )
                }

                // Keyboard focus can actually land on each field (what Tab does when it reaches them).
                inputs.forEach { input ->
                    input.requestFocus()
                    assertSame(input, view.scene.focusOwner, "focus reaches ${input.javaClass.simpleName}")
                }
            }
        } finally {
            E2eFx.onFx { view.onShellShutdown() }
            server.shutdown()
        }
    }
}
