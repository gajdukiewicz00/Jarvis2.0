package org.jarvis.desktop.e2e.accessibility

import javafx.scene.Node
import javafx.scene.control.Button
import javafx.scene.control.Label
import javafx.scene.control.TextArea
import javafx.scene.control.TextField
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.jarvis.desktop.e2e.E2eFx
import org.jarvis.desktop.features.finance.FinanceReviewView
import org.jarvis.desktop.features.finance.TransactionEditDialog
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test

/**
 * Accessibility regression coverage for [TransactionEditDialog] and the
 * [FinanceReviewView] draft queues (parsed batch + persisted inbox).
 */
class FinanceDialogAccessibilityE2eTest {

    @Test
    fun `every field in the edit dialog is labelled via labelFor, and amount explains its own requirement`() {
        assumeTrue(E2eFx.toolkitAvailable(), "JavaFX toolkit unavailable")
        val dialog = E2eFx.onFx {
            TransactionEditDialog.buildEdit(
                initial = TransactionEditDialog.Fields(amount = "10.00", currency = "USD", category = "food", merchant = "Cafe")
            )
        }
        E2eFx.onFx {
            val fields = E2eFx.findAll<TextField>(dialog.body)
            val labels = E2eFx.findAll<Label>(dialog.body)
            assertTrue(fields.size >= 4, "amount/currency/category/merchant fields should all be present")
            fields.forEach { field ->
                assertTrue(
                    labels.any { it.labelFor === field },
                    "field with prompt '${field.promptText}' should have a Label wired via labelFor"
                )
            }
            val amountField = fields.first { it.promptText == TransactionEditDialog.AMOUNT_PROMPT }
            assertTrue(
                !amountField.accessibleHelp.isNullOrBlank(),
                "amount field should explain WHY a bad value blocks confirm (accessibleHelp)"
            )
        }
    }

    // ---- FinanceReviewView: disambiguating repeated Edit/Reject/Approve buttons ----

    private fun jsonInboxWithTwoDrafts(): String =
        """
        {
          "items": [
            {"id": 1, "amount": "10.00", "currency": "PLN", "merchant": "Lidl", "category": "groceries",
             "confidence": "MEDIUM", "status": "DRAFT", "occurredAt": "2026-07-01", "notes": ""},
            {"id": 2, "amount": "20.00", "currency": "EUR", "merchant": "Uber", "category": "transport",
             "confidence": "LOW", "status": "DRAFT", "occurredAt": "2026-07-02", "notes": ""}
          ],
          "page": 0, "size": 20, "totalElements": 2, "totalPages": 1
        }
        """.trimIndent()

    private fun contentOf(view: FinanceReviewView): Node =
        E2eFx.onFx { requireNotNull(view.content) { "FinanceReviewView content was not built" } }

    @Test
    fun `Approve buttons across two persisted drafts have distinct accessibleText`() {
        assumeTrue(E2eFx.toolkitAvailable(), "JavaFX toolkit unavailable")
        val server = MockWebServer()
        server.enqueue(
            MockResponse().setHeader("Content-Type", "application/json").setBody(jsonInboxWithTwoDrafts())
        )
        server.start()
        try {
            val view = E2eFx.onFx { FinanceReviewView(E2eFx.apiClientFor(server)) }
            val root = contentOf(view)
            E2eFx.onFx { view.onRouteActivated() }
            E2eFx.waitForFx(description = "both drafts rendered") {
                E2eFx.hasText(root, "Lidl") && E2eFx.hasText(root, "Uber")
            }

            E2eFx.onFx {
                val approveButtons = E2eFx.findAll<Button>(root).filter { it.text == "Approve" }
                assertTrue(approveButtons.size >= 2, "expected an Approve button per draft card")
                val names = approveButtons.map { it.accessibleText }
                assertTrue(names.all { !it.isNullOrBlank() }, "every Approve button needs an accessible name: $names")
                assertNotEquals(
                    names[0],
                    names[1],
                    "two different drafts must not share the exact same accessible name for 'Approve'"
                )
                assertTrue(names.any { it?.contains("Lidl") == true }, "one Approve button should name Lidl: $names")
                assertTrue(names.any { it?.contains("Uber") == true }, "one Approve button should name Uber: $names")
            }
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `parsed-batch queue cards also give Edit-Reject-Approve a per-draft accessible name`() {
        assumeTrue(E2eFx.toolkitAvailable(), "JavaFX toolkit unavailable")
        val server = MockWebServer()
        server.enqueue(
            MockResponse().setHeader("Content-Type", "application/json").setBody(
                """
                {"imported": 0, "totalRows": 1, "needsReview": [
                  {"confidence": "LOW", "needsReview": true, "amount": "12.30", "currency": "EUR",
                   "merchant": "Uber", "category": "transport", "cardMask": "*5678",
                   "occurredAt": "2026-07-02", "rawMasked": "raw", "notes": []}
                ]}
                """.trimIndent()
            )
        )
        server.start()
        try {
            val view = E2eFx.onFx { FinanceReviewView(E2eFx.apiClientFor(server)) }
            val root = contentOf(view)
            E2eFx.onFx {
                E2eFx.find<TextArea>(root)!!.text = "some raw notification"
                E2eFx.findAll<Button>(root).first { it.text == "Parse batch" }.fire()
            }
            E2eFx.waitForFx(description = "parsed draft card rendered") { E2eFx.hasText(root, "Uber") }

            E2eFx.onFx {
                val approve = E2eFx.findAll<Button>(root).first { it.text == "Approve" }
                assertTrue(
                    approve.accessibleText?.contains("Uber") == true,
                    "Approve button accessible name should identify the draft: ${approve.accessibleText}"
                )
            }
        } finally {
            server.shutdown()
        }
    }
}
