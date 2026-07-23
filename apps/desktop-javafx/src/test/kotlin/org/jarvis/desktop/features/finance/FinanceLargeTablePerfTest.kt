package org.jarvis.desktop.features.finance

import javafx.scene.control.TableView
import org.jarvis.desktop.api.ApiClient
import org.jarvis.desktop.config.ConfigSource
import org.jarvis.desktop.config.ResolvedDesktopConfig
import org.jarvis.desktop.e2e.E2eFx
import org.jarvis.desktop.features.finance.FinanceReadModel.FinanceSummary
import org.jarvis.desktop.features.finance.FinanceReadModel.Transaction
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.util.Locale

/**
 * Performance / virtualization regression guard for the Finance table at 10,000 rows.
 *
 * Headless JavaFX cannot render virtualized cells, so this asserts on `TableView.items`
 * and pure logic timings rather than on visible rows. It also proves the load happens
 * OFF the FX thread: a deliberately slow fake read model would freeze the FX thread if
 * it were ever invoked on it.
 */
class FinanceLargeTablePerfTest {

    private val deadConfig: () -> ResolvedDesktopConfig = {
        ResolvedDesktopConfig(
            apiGatewayBaseUrl = "http://127.0.0.1:1",
            apiBaseUrl = "http://127.0.0.1:1/api/v1",
            voiceWebSocketUrl = "ws://127.0.0.1:1/ws/voice",
            pcControlWebSocketUrl = "ws://127.0.0.1:1/ws/pc-control",
            locale = Locale.ENGLISH,
            voiceLanguage = "en-US",
            apiGatewaySource = ConfigSource.MANUAL_PERSISTED_SETTINGS,
            apiGatewayReason = "perf test",
            usesManualEndpointOverride = true,
        )
    }
    private fun deadClient() = ApiClient(deadConfig)

    private inline fun measureMs(block: () -> Unit): Long {
        val start = System.nanoTime()
        block()
        return (System.nanoTime() - start) / 1_000_000
    }

    @Test
    fun `binding, filtering, sorting and totalling 10k rows stay under threshold`() {
        val fixtures = FinanceFixtures.transactions(
            n = 10_000,
            longNames = true,
            multiCurrency = true,
            withInvalid = true,
            withDuplicates = true,
        )
        assertEquals(10_000, fixtures.size)

        val table = E2eFx.onFx { FinanceTable() }

        val bindMs = measureMs { E2eFx.onFx { table.setItems(fixtures) } }
        val filterMs = measureMs {
            FinanceFilter.apply(fixtures, FinanceQuery(currency = "EUR", search = "Кофейня"))
        }
        val sortMs = measureMs {
            fixtures.sortedBy { MoneyFormatter.parse(it.amount) ?: BigDecimal.ZERO }
        }
        val totalMs = measureMs {
            MoneyFormatter.sumByCurrency(fixtures, currency = { it.currency }, amount = { it.amount })
        }

        println("[FinancePerf] bind(items.setAll)=${bindMs}ms filter=${filterMs}ms sort=${sortMs}ms totals=${totalMs}ms")

        // Virtualization: 10,000 rows live in the TableView's items model, NOT as 10,000 nodes.
        E2eFx.onFx {
            assertTrue(table.view is TableView<*>, "must use a virtualized TableView")
            assertEquals(10_000, table.view.items.size)
            assertTrue(
                table.view.childrenUnmodifiable.size < 100,
                "rows must not be eagerly materialized as nodes (was ${table.view.childrenUnmodifiable.size})",
            )
        }

        // Regression thresholds (generous — this is a guard, not a micro-benchmark).
        assertTrue(bindMs < 5_000, "binding 10k rows took ${bindMs}ms")
        assertTrue(filterMs < 3_000, "filtering 10k rows took ${filterMs}ms")
        assertTrue(sortMs < 3_000, "sorting 10k rows took ${sortMs}ms")
        assertTrue(totalMs < 3_000, "totalling 10k rows took ${totalMs}ms")
    }

    @Test
    fun `the view loads 10k rows off the FX thread`() {
        val fixtures = FinanceFixtures.transactions(10_000, multiCurrency = true)
        val loadDelayMs = 400L

        val slowModel = object : FinanceReadModel(deadClient()) {
            override fun listTransactions(): List<Transaction> {
                Thread.sleep(loadDelayMs) // would freeze the FX thread if called on it
                return fixtures
            }

            override fun summarizeMonth(month: String?): FinanceSummary =
                throw IllegalStateException("summary unavailable in this test")
        }

        val view = E2eFx.onFx { FinanceView(deadClient(), slowModel) }

        // Activating the route must return immediately — the slow load runs on the worker.
        val activateMs = measureMs { E2eFx.onFx { view.onRouteActivated() } }
        assertTrue(
            activateMs < loadDelayMs,
            "onRouteActivated blocked the FX thread for ${activateMs}ms (>= ${loadDelayMs}ms load)",
        )

        E2eFx.waitForFx(description = "10k rows bound into the table off-thread") {
            (E2eFx.find<TableView<*>>(view)?.items?.size ?: 0) == 10_000
        }

        E2eFx.onFx { view.onShellShutdown() }
    }
}
