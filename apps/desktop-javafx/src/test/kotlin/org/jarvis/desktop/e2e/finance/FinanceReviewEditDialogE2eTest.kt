package org.jarvis.desktop.e2e.finance

import javafx.scene.control.TextField
import org.jarvis.desktop.components.ScrollableDialog
import org.jarvis.desktop.e2e.E2eFx
import org.jarvis.desktop.features.finance.TransactionEditDialog
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The review/edit surface now builds its form through [ScrollableDialog] (replacing the old
 * hand-rolled `Dialog<ButtonType>` blocks). Built headlessly (never shown — `showAndWait` would
 * block), so we can inspect the scene graph and run the amount validator directly.
 */
class FinanceReviewEditDialogE2eTest {

    private fun amountField(dialog: ScrollableDialog): TextField =
        E2eFx.findAll<TextField>(dialog.body).first { it.promptText == TransactionEditDialog.AMOUNT_PROMPT }

    @Test
    fun `edit dialog is a ScrollableDialog seeded from the draft fields`() {
        E2eFx.onFx {
            val dialog = TransactionEditDialog.buildEdit(
                TransactionEditDialog.Fields(amount = "45.00", currency = "PLN", category = "groceries", merchant = "Lidl"),
            )
            val fields = E2eFx.findAll<TextField>(dialog.body)
            assertTrue(fields.any { it.text == "45.00" }, "amount seeded")
            assertTrue(fields.any { it.text == "Lidl" }, "merchant seeded")
            // It really is the shared ScrollableDialog (styled confirm button present).
            assertTrue(dialog.confirmButton?.styleClass?.contains("shell-action-button") == true)
        }
    }

    @Test
    fun `a non-parseable amount fails validation and blocks confirm`() {
        E2eFx.onFx {
            val dialog = TransactionEditDialog.buildEdit(
                TransactionEditDialog.Fields(amount = "10.00", currency = "PLN", category = "x", merchant = "y"),
            )
            amountField(dialog).text = "not a number"
            assertFalse(dialog.validateAndReveal(), "bad amount must veto the confirm")
        }
    }

    @Test
    fun `a comma-decimal amount passes validation and reads back the edited fields`() {
        E2eFx.onFx {
            val dialog = TransactionEditDialog.buildEdit(
                TransactionEditDialog.Fields(amount = "10.00", currency = "PLN", category = "x", merchant = "y"),
            )
            amountField(dialog).text = "12,50"
            assertTrue(dialog.validateAndReveal(), "comma decimal is a valid amount")

            val fields = TransactionEditDialog.readFields(dialog)
            assertEquals("12,50", fields.amount)
            assertEquals("PLN", fields.currency)
        }
    }

    @Test
    fun `the add dialog validates the same way`() {
        E2eFx.onFx {
            val dialog = TransactionEditDialog.buildAdd()
            assertFalse(dialog.validateAndReveal(), "an empty amount is invalid for a new expense")
            amountField(dialog).text = "99.99"
            assertTrue(dialog.validateAndReveal())
        }
    }
}
