package org.jarvis.desktop.e2e.finance

import javafx.event.ActionEvent
import javafx.scene.Node
import javafx.scene.control.CheckMenuItem
import javafx.scene.control.ComboBox
import javafx.scene.control.MenuButton
import javafx.scene.control.TableColumn
import javafx.scene.control.TableView
import org.jarvis.desktop.api.ApiClient
import org.jarvis.desktop.config.ConfigSource
import org.jarvis.desktop.config.ResolvedDesktopConfig
import org.jarvis.desktop.e2e.E2eFx
import org.jarvis.desktop.features.finance.FinanceFilter
import org.jarvis.desktop.features.finance.FinanceFixtures
import org.jarvis.desktop.features.finance.FinanceReadModel
import org.jarvis.desktop.features.finance.FinanceReadModel.FinanceSummary
import org.jarvis.desktop.features.finance.FinanceReadModel.Transaction
import org.jarvis.desktop.features.finance.FinanceRowClassifier
import org.jarvis.desktop.features.finance.FinanceView
import org.jarvis.desktop.features.finance.RowKind
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.util.Locale

/**
 * Items-based E2E for the rebuilt [FinanceView]: injects fixtures through a fake read model
 * (no server) and asserts the virtualized TableView.items, filter wiring, column toggling and
 * summary rendering at 0 / 100 / 10,000 transactions.
 */
class FinanceViewLargeTableE2eTest {

    private val deadClient = ApiClient({
        ResolvedDesktopConfig(
            apiGatewayBaseUrl = "http://127.0.0.1:1",
            apiBaseUrl = "http://127.0.0.1:1/api/v1",
            voiceWebSocketUrl = "ws://127.0.0.1:1/ws/voice",
            pcControlWebSocketUrl = "ws://127.0.0.1:1/ws/pc-control",
            locale = Locale.ENGLISH,
            voiceLanguage = "en-US",
            apiGatewaySource = ConfigSource.MANUAL_PERSISTED_SETTINGS,
            apiGatewayReason = "e2e",
            usesManualEndpointOverride = true,
        )
    })

    private inner class FakeModel(
        val txs: List<Transaction>,
        val summary: FinanceSummary? = null,
    ) : FinanceReadModel(deadClient) {
        override fun listTransactions(): List<Transaction> = txs
        override fun summarizeMonth(month: String?): FinanceSummary =
            summary ?: throw IllegalStateException("summary unavailable")
    }

    private fun table(view: FinanceView): TableView<*> =
        requireNotNull(E2eFx.find<TableView<*>>(view)) { "FinanceView must contain a TableView" }

    private fun loadView(model: FinanceModelFixture): FinanceView {
        val view = E2eFx.onFx { FinanceView(deadClient, model.model) }
        E2eFx.onFx { view.onRouteActivated() }
        E2eFx.waitForFx(description = "table bound to ${model.expected} rows") {
            table(view).items.size == model.expected
        }
        return view
    }

    private inner class FinanceModelFixture(val model: FinanceReadModel, val expected: Int)

    // ------------------------------------------------------------------ 0 rows

    @Test
    fun `zero transactions renders an empty table and an honest status`() {
        val view = loadView(FinanceModelFixture(FakeModel(emptyList()), 0))
        E2eFx.onFx {
            assertEquals(0, table(view).items.size)
            assertTrue(
                E2eFx.hasText(view, "No transactions recorded yet"),
                "empty load should say so: ${E2eFx.visibleText(view)}",
            )
        }
        E2eFx.onFx { view.onShellShutdown() }
    }

    // ---------------------------------------------------------------- 100 rows

    @Test
    fun `100 transactions populate the table and the currency filter narrows it`() {
        val txs = FinanceFixtures.transactions(100, multiCurrency = true)
        val view = loadView(FinanceModelFixture(FakeModel(txs), 100))

        val eurCount = txs.count { it.currency == "EUR" }
        E2eFx.onFx {
            val currencyCombo = E2eFx.findAll<ComboBox<String>>(view).first { it.promptText == "Currency" }
            currencyCombo.value = "EUR"
        }
        E2eFx.waitForFx(description = "currency filter applied") {
            table(view).items.size == eurCount
        }
        E2eFx.onFx {
            @Suppress("UNCHECKED_CAST")
            val items = table(view).items as List<Transaction>
            assertTrue(items.all { it.currency == "EUR" }, "filtered rows should all be EUR")
        }
        E2eFx.onFx { view.onShellShutdown() }
    }

    // -------------------------------------------------------------- 10000 rows

    @Test
    fun `10k transactions load, toggle an optional column, and expose invalid + duplicate rows`() {
        val txs = FinanceFixtures.transactions(
            10_000, longNames = true, multiCurrency = true, withInvalid = true, withDuplicates = true,
        )
        val view = loadView(FinanceModelFixture(FakeModel(txs), 10_000))

        E2eFx.onFx {
            val tv = table(view)
            assertEquals(10_000, tv.items.size)

            // The optional "Source" column starts hidden and toggles visible via the Columns menu.
            val sourceCol = tv.columns.first { it.text == "Source" } as TableColumn<*, *>
            assertFalse(sourceCol.isVisible, "optional Source column starts collapsed")

            val menu = E2eFx.findAll<MenuButton>(view).first { it.text == "Columns" }
            val sourceItem = menu.items.filterIsInstance<CheckMenuItem>().first { it.text == "Source" }
            sourceItem.isSelected = true
            sourceItem.onAction.handle(ActionEvent())
            assertTrue(sourceCol.isVisible, "toggling the menu item reveals the Source column")

            // Essential columns are always present.
            val titles = tv.columns.map { it.text }
            assertTrue(titles.any { it.startsWith("Merchant") })
            assertTrue("Amount" in titles && "Cur." in titles && "Status" in titles)

            // Invalid + duplicate records are classifiable from the bound items.
            @Suppress("UNCHECKED_CAST")
            val items = tv.items as List<Transaction>
            val keys = FinanceRowClassifier.duplicateKeys(items)
            val kinds = items.groupingBy { FinanceRowClassifier.classify(it, keys) }.eachCount()
            assertTrue((kinds[RowKind.INVALID] ?: 0) > 0, "invalid rows present")
            assertTrue((kinds[RowKind.DUPLICATE] ?: 0) > 0, "duplicate rows present")
        }
        E2eFx.onFx { view.onShellShutdown() }
    }

    // ---------------------------------------------------------------- summary

    @Test
    fun `monthly summary renders Decimal-safe totals when available`() {
        val summary = FinanceSummary(
            month = "2026-07",
            totalIncome = BigDecimal("1000.00"),
            totalExpense = BigDecimal("250.50"),
            currency = "PLN",
            byCategory = emptyMap(),
        )
        val txs = FinanceFixtures.transactions(10)
        val view = loadView(FinanceModelFixture(FakeModel(txs, summary), 10))
        E2eFx.waitForFx(description = "summary rendered") { E2eFx.hasText(view, "749.50 PLN") }
        E2eFx.onFx {
            assertTrue(E2eFx.hasText(view, "2026-07"))
            assertTrue(E2eFx.hasText(view, "250.50 PLN"), "expense total shown Decimal-safe")
        }
        E2eFx.onFx { view.onShellShutdown() }
    }

    @Test
    fun `an unavailable monthly summary degrades to a retry, never a fabricated total`() {
        val txs = FinanceFixtures.transactions(10)
        val view = loadView(FinanceModelFixture(FakeModel(txs, summary = null), 10))
        E2eFx.waitForFx(description = "summary degradation shown") {
            E2eFx.hasText(view, "Monthly summary unavailable")
        }
        E2eFx.onFx {
            assertTrue(
                E2eFx.findAll<javafx.scene.control.Button>(view).any {
                    it.text == "Retry monthly summary" && it.isVisible
                },
                "a retry affordance should appear when the summary is unavailable",
            )
            // Local per-currency totals still render (they never come from the failed summary).
            assertTrue(E2eFx.hasText(view, "Totals"), "local totals still shown: ${E2eFx.visibleText(view)}")
        }
        E2eFx.onFx { view.onShellShutdown() }
    }

    @Test
    fun `dateOf ordering sanity - months extractor sees multiple months in fixtures`() {
        // Guards the filter option feed the view depends on.
        val months = FinanceFilter.months(FinanceFixtures.transactions(500))
        assertTrue(months.size > 1)
    }
}
