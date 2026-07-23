package org.jarvis.desktop.features.finance

import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.jarvis.desktop.api.ApiClient
import org.jarvis.desktop.config.ConfigSource
import org.jarvis.desktop.config.ResolvedDesktopConfig
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.util.Locale

/**
 * Covers the fields/endpoints added on top of the legacy [FinanceReadModelTest]:
 * defensive parsing of the richer expense fields and the monthly summary.
 */
class FinanceReadModelExtendedTest {

    private fun configFor(server: MockWebServer): () -> ResolvedDesktopConfig {
        val baseUrl = server.url("/").toString().removeSuffix("/")
        return {
            ResolvedDesktopConfig(
                apiGatewayBaseUrl = baseUrl,
                apiBaseUrl = "$baseUrl/api/v1",
                voiceWebSocketUrl = "$baseUrl/ws/voice",
                pcControlWebSocketUrl = "$baseUrl/ws/pc-control",
                locale = Locale.ENGLISH,
                voiceLanguage = "en-US",
                apiGatewaySource = ConfigSource.MANUAL_PERSISTED_SETTINGS,
                apiGatewayReason = "test",
                usesManualEndpointOverride = true,
            )
        }
    }

    private fun modelFor(server: MockWebServer) = FinanceReadModel(ApiClient(configFor(server)))

    @Test
    fun `listTransactions captures merchant occurredAt source type and status defensively`() {
        val server = MockWebServer()
        server.enqueue(
            MockResponse().setHeader("Content-Type", "application/json").setBody(
                """
                [
                  {"amount":"45.00","currency":"PLN","category":"groceries","description":"Lidl run",
                   "merchant":"Lidl","occurredAt":"2026-07-01","source":"sms","type":"EXPENSE",
                   "status":"OK","createdAt":"2026-07-01T10:00:00Z"}
                ]
                """.trimIndent()
            )
        )
        try {
            server.start()
            val tx = modelFor(server).listTransactions().first()
            assertEquals("Lidl", tx.merchant)
            assertEquals("2026-07-01", tx.occurredAt)
            assertEquals("sms", tx.source)
            assertEquals("EXPENSE", tx.type)
            assertEquals("OK", tx.status)
            assertEquals("45.00", tx.amount)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `listTransactions tolerates missing rich fields`() {
        val server = MockWebServer()
        server.enqueue(
            MockResponse().setHeader("Content-Type", "application/json")
                .setBody("""[{"amount":"9.99","currency":"EUR","category":"misc"}]""")
        )
        try {
            server.start()
            val tx = modelFor(server).listTransactions().first()
            assertEquals("", tx.merchant)
            assertEquals("", tx.source)
            assertEquals("", tx.status)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `summarizeMonth parses the FinanceSummaryDTO with Decimal-safe totals`() {
        val server = MockWebServer()
        server.enqueue(
            MockResponse().setHeader("Content-Type", "application/json").setBody(
                """
                {
                  "month":"2026-07","totalIncome":"1000.00","totalExpense":"250.50","currency":"PLN",
                  "byCategory":{"groceries":"120.30","transport":"130.20"}
                }
                """.trimIndent()
            )
        )
        try {
            server.start()
            val summary = modelFor(server).summarizeMonth("2026-07")

            assertEquals("2026-07", summary.month)
            assertEquals(0, BigDecimal("1000.00").compareTo(summary.totalIncome))
            assertEquals(0, BigDecimal("250.50").compareTo(summary.totalExpense))
            assertEquals(0, BigDecimal("749.50").compareTo(summary.net))
            assertEquals("PLN", summary.currency)
            assertEquals(0, BigDecimal("120.30").compareTo(summary.byCategory.getValue("groceries")))

            val request = server.takeRequest()
            assertEquals("GET", request.method)
            assertTrue(request.path!!.contains("/life/finance/summary/month"))
            assertTrue(request.path!!.contains("month=2026-07"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `summarizeMonth throws on backend error so the caller can degrade honestly`() {
        val server = MockWebServer()
        server.enqueue(MockResponse().setResponseCode(500).setBody("boom"))
        try {
            server.start()
            assertThrows(Exception::class.java) { modelFor(server).summarizeMonth() }
        } finally {
            server.shutdown()
        }
    }
}
