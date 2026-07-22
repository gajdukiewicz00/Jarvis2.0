package org.jarvis.desktop.components

import javafx.scene.control.Button
import javafx.scene.control.ScrollPane
import javafx.scene.control.TextField
import javafx.scene.input.KeyCode
import javafx.scene.input.KeyEvent
import javafx.scene.layout.VBox
import javafx.stage.Screen
import org.jarvis.desktop.e2e.E2eFx
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Headless structural tests for [ScrollableDialog]. Every dialog is created with the
 * non-blocking [ScrollableDialog.build] and inspected in place — we never call
 * `showAndWait()`, whose nested modal loop never returns under Monocle headless (see
 * the E2E manifest notes across the suite).
 *
 * The four core guarantees asserted here mirror the component contract:
 *  1. a long, multilingual body is wrapped and confined to a height-bounded scroll region;
 *  2. the confirm/cancel buttons live in the fixed footer, never inside the scroll body;
 *  3. a destructive dialog swallows Escape so it cannot be dismissed without an explicit choice;
 *  4. a destructive dialog's initial focus/default lands on the SAFE (cancel) button.
 */
class ScrollableDialogTest {

    private fun escapePressed(): KeyEvent =
        KeyEvent(KeyEvent.KEY_PRESSED, "", "", KeyCode.ESCAPE, false, false, false, false)

    @Test
    fun `long multilingual body wraps and stays inside a height-bounded scroll pane`() {
        val longBody = ("Подтвердите действие с устройством безопасности. ".repeat(30)) +
            ("Potwierdź operację na urządzeniu zabezpieczającym drzwi. ".repeat(30))

        val dialog = E2eFx.onFx {
            ScrollableDialog.build(title = "Confirm", bodyText = longBody, destructive = true)
        }

        E2eFx.onFx {
            val scroll = dialog.scrollPane
            assertTrue(scroll.isFitToWidth, "body must fit width so text wraps instead of overflowing")
            assertEquals(ScrollPane.ScrollBarPolicy.NEVER, scroll.hbarPolicy)
            assertEquals(ScrollPane.ScrollBarPolicy.AS_NEEDED, scroll.vbarPolicy)

            assertTrue(scroll.maxHeight.isFinite() && scroll.maxHeight > 0.0, "body height must be capped")
            val cap = Screen.getPrimary().visualBounds.height * ScrollableDialog.MAX_HEIGHT_FRACTION
            assertTrue(
                scroll.maxHeight <= cap,
                "body max height ${scroll.maxHeight} must stay within 80% of screen ($cap)"
            )

            // The long copy lives INSIDE the scroll content, and its label wraps.
            assertSame(dialog.body, scroll.content, "scroll content must be the dialog body")
            assertTrue(E2eFx.hasText(scroll, "Potwierdź"), "the Polish copy is rendered in the body")
        }
    }

    @Test
    fun `confirm and cancel buttons live in the footer not the scrollable body`() {
        val dialog = E2eFx.onFx {
            ScrollableDialog.build(
                title = "Confirm",
                bodyText = "A plain confirmation body with no controls.",
                confirmLabel = "Do it",
                cancelLabel = "Cancel",
            )
        }

        E2eFx.onFx {
            // Registered as fixed-footer button types.
            assertTrue(dialog.dialogPane.buttonTypes.contains(dialog.confirmType))
            assertTrue(dialog.dialogPane.buttonTypes.contains(dialog.cancelType))

            // The scrollable body contains NO action buttons — they cannot scroll away.
            val bodyButtons = E2eFx.findAll<Button>(dialog.scrollPane.content!!)
            assertTrue(bodyButtons.isEmpty(), "the scroll body must not contain buttons, found $bodyButtons")

            // The footer buttons exist and carry the design-system action class.
            val confirm = dialog.confirmButton
            assertNotNull(confirm, "confirm button should be created eagerly")
            assertTrue(confirm!!.styleClass.contains("shell-action-button"))
        }
    }

    @Test
    fun `a destructive dialog consumes Escape so it cannot be dismissed`() {
        val dialog = E2eFx.onFx {
            ScrollableDialog.build(title = "Reset", bodyText = "Destructive body", destructive = true)
        }

        // Probe with a downstream KEY_PRESSED handler. The Escape veto is an event FILTER (capture
        // phase), so if it swallows Escape, our handler (bubble phase) never runs. Asserting on the
        // fired event's own isConsumed is unreliable: Event.fireEvent copies an untargeted event, so
        // the FILTER consumes the copy, never the instance the test holds.
        val reachedHandler = E2eFx.onFx {
            var reached = false
            dialog.dialogPane.addEventHandler(KeyEvent.KEY_PRESSED) {
                if (it.code == KeyCode.ESCAPE) reached = true
            }
            dialog.dialogPane.fireEvent(escapePressed())
            reached
        }
        assertFalse(reachedHandler, "a destructive dialog must swallow Escape before it can trigger cancel")
    }

    @Test
    fun `a safe dialog leaves Escape unconsumed so it can be dismissed`() {
        val dialog = E2eFx.onFx {
            ScrollableDialog.build(title = "Info", bodyText = "Safe body", destructive = false)
        }

        val reachedHandler = E2eFx.onFx {
            var reached = false
            dialog.dialogPane.addEventHandler(KeyEvent.KEY_PRESSED) {
                if (it.code == KeyCode.ESCAPE) reached = true
            }
            dialog.dialogPane.fireEvent(escapePressed())
            reached
        }
        assertTrue(reachedHandler, "a non-destructive dialog should let Escape through so it can cancel")
    }

    @Test
    fun `a destructive dialog defaults focus to the safe cancel button`() {
        val dialog = E2eFx.onFx {
            ScrollableDialog.build(title = "Reset", bodyText = "Destructive body", destructive = true)
        }

        E2eFx.onFx {
            assertSame(
                dialog.cancelType,
                dialog.defaultFocusButtonType,
                "destructive default focus must be the safe (cancel) button"
            )
            assertEquals(false, dialog.confirmButton?.isDefaultButton, "destructive confirm must not be default")
            assertEquals(true, dialog.cancelButton?.isDefaultButton, "cancel is the default landing spot")
            assertTrue(
                dialog.confirmButton?.styleClass?.contains("shell-action-button-danger") == true,
                "destructive confirm must be visually distinct"
            )
        }
    }

    @Test
    fun `a non-destructive dialog defaults focus to the confirm button`() {
        val dialog = E2eFx.onFx {
            ScrollableDialog.build(title = "Save", bodyText = "Safe body", destructive = false)
        }

        E2eFx.onFx {
            assertSame(dialog.confirmType, dialog.defaultFocusButtonType)
            assertEquals(true, dialog.confirmButton?.isDefaultButton)
        }
    }

    @Test
    fun `validation vetoes confirm and reveals the invalid field`() {
        val field = TextField()
        val dialog = E2eFx.onFx {
            ScrollableDialog.build(
                title = "Form",
                bodyNode = VBox(field),
                validator = { if (field.text.isNullOrBlank()) field else null },
            )
        }

        E2eFx.onFx {
            assertFalse(dialog.validateAndReveal(), "a blank required field is invalid, confirm is vetoed")
            field.text = "kitchen light"
            assertTrue(dialog.validateAndReveal(), "a filled field passes validation")
        }
    }
}
