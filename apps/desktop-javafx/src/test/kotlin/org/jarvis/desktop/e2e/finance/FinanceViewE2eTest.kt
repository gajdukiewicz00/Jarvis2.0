package org.jarvis.desktop.e2e.finance

import javafx.scene.Node
import javafx.scene.control.TableView
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.jarvis.desktop.e2e.E2eFx
import org.jarvis.desktop.features.finance.FinanceReadModel.Transaction
import org.jarvis.desktop.features.finance.FinanceView
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * TRUE UI end-to-end journeys for the rebuilt Finance panel against a real [MockWebServer].
 *
 * The panel is now a virtualized [TableView] inside a fit-to-viewport [ScrollPane]; headless
 * JavaFX cannot render virtualized cells, so assertions target `TableView.items` (the model the
 * user's rows are drawn from) plus the always-visible status/summary labels. Fixture-driven
 * behaviour (filters, column toggling, 10k rows) lives in [FinanceViewLargeTableE2eTest]; here we
 * prove the real read-model -> view wiring hits the right life-tracker endpoints.
 *
 * ApiClient prefixes endpoints with `/api/v1`, so requests hit `/api/v1/life/finance/...`.
 */
class FinanceViewE2eTest {

    private fun jsonResponse(body: String): MockResponse =
        MockResponse().setHeader("Content-Type", "application/json").setBody(body)

    private fun table(view: FinanceView): TableView<*> =
        requireNotNull(E2eFx.find<TableView<*>>(view)) { "FinanceView must contain a TableView" }

    @Suppress("UNCHECKED_CAST")
    private fun items(view: FinanceView): List<Transaction> = table(view).items as List<Transaction>

    @Test
    fun `happy path - onRouteActivated loads transactions into the table and requests the summary`() {
        val server = MockWebServer()
        server.enqueue(
            jsonResponse(
                """
                [
                  {"amount":"12.30","currency":"EUR","category":"transport","description":"Uber",
                   "merchant":"Uber","occurredAt":"2026-07-01","source":"sms","type":"EXPENSE","createdAt":"2026-07-01"}
                ]
                """.trimIndent()
            )
        )
        server.enqueue(
            jsonResponse(
                """{"month":"2026-07","totalIncome":"0.00","totalExpense":"12.30","currency":"EUR","byCategory":{}}"""
            )
        )
        server.start()
        try {
            val view = E2eFx.onFx { FinanceView(E2eFx.apiClientFor(server)) }
            val root: Node = view

            E2eFx.onFx {
                assertTrue(
                    E2eFx.hasText(root, "Refresh to load recent transactions"),
                    "status should show its initial hint before activation",
                )
            }

            E2eFx.onFx { view.onRouteActivated() }

            E2eFx.waitForFx(description = "transaction bound into the table") { items(view).size == 1 }

            E2eFx.onFx {
                val tx = items(view).first()
                assertEquals("12.30", tx.amount)
                assertEquals("EUR", tx.currency)
                assertEquals("Uber", tx.merchant)
                assertTrue(E2eFx.hasText(root, "12.30 EUR"), "summary/local totals surface the amount")
            }

            val expenses = server.takeRequest()
            assertEquals("GET", expenses.method)
            assertTrue(expenses.path!!.contains("/api/v1/life/finance/expenses"), "path was ${expenses.path}")

            val summary = server.takeRequest()
            assertEquals("GET", summary.method)
            assertTrue(summary.path!!.contains("/api/v1/life/finance/summary/month"), "path was ${summary.path}")
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `error path - transactions load 500 surfaces an unavailable status`() {
        val server = MockWebServer()
        server.enqueue(
            MockResponse().setResponseCode(500).setHeader("Content-Type", "application/json")
                .setBody("""{"error":"life-tracker offline"}""")
        )
        server.start()
        try {
            val view = E2eFx.onFx { FinanceView(E2eFx.apiClientFor(server)) }
            val root: Node = view
            E2eFx.onFx { view.onRouteActivated() }

            E2eFx.waitForFx(description = "error status surfaced") { E2eFx.hasText(root, "Unavailable") }

            E2eFx.onFx {
                assertTrue(
                    E2eFx.hasText(root, "Server error (500)"),
                    "status label should show the mapped 5xx error: ${E2eFx.visibleText(root)}",
                )
                assertEquals(0, items(view).size, "no rows on a failed load")
            }

            val req = server.takeRequest()
            assertEquals("GET", req.method)
            assertTrue(req.path!!.contains("/api/v1/life/finance/expenses"), "path was ${req.path}")
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `edge path - an empty expenses payload leaves an empty table and an honest status`() {
        val server = MockWebServer()
        server.enqueue(jsonResponse("[]"))
        server.enqueue(jsonResponse("""{"month":"2026-07","totalIncome":"0","totalExpense":"0","currency":"PLN","byCategory":{}}"""))
        server.start()
        try {
            val view = E2eFx.onFx { FinanceView(E2eFx.apiClientFor(server)) }
            val root: Node = view
            E2eFx.onFx { view.onRouteActivated() }

            E2eFx.waitForFx(description = "empty status surfaced") {
                E2eFx.hasText(root, "No transactions recorded yet")
            }
            E2eFx.onFx { assertEquals(0, items(view).size) }
        } finally {
            server.shutdown()
        }
    }
}
