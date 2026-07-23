package org.jarvis.desktop.e2e.accessibility

import javafx.scene.control.ComboBox
import javafx.scene.control.Label
import javafx.scene.control.TextField
import javafx.scene.input.KeyCode
import javafx.scene.input.KeyEvent
import org.jarvis.desktop.api.ApiClient
import org.jarvis.desktop.config.ConfigSource
import org.jarvis.desktop.config.ResolvedDesktopConfig
import org.jarvis.desktop.e2e.E2eFx
import org.jarvis.desktop.features.finance.FinanceReadModel.Transaction
import org.jarvis.desktop.features.finance.FinanceTable
import org.jarvis.desktop.features.finance.FinanceView
import org.jarvis.desktop.features.finance.RowKind
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import java.util.Locale

/**
 * Accessibility regression coverage for [FinanceView] and [FinanceTable].
 *
 * See [PlannerAccessibilityE2eTest] for why keyboard-shortcut assertions use the
 * "probe handler never reached" technique instead of real `.isFocused` state.
 */
class FinanceAccessibilityE2eTest {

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
                apiGatewayReason = "finance accessibility test",
                usesManualEndpointOverride = true
            )
        }
    )

    private fun buildView(): FinanceView = E2eFx.onFx { FinanceView(deadApiClient()) }

    private fun keyPressed(code: KeyCode, shortcutDown: Boolean): KeyEvent =
        KeyEvent(KeyEvent.KEY_PRESSED, "", "", code, false, shortcutDown, false, false)

    @Test
    fun `search field has an accessible name and filter combos are labelled via labelFor`() {
        assumeTrue(E2eFx.toolkitAvailable(), "JavaFX toolkit unavailable")
        val view = buildView()
        E2eFx.onFx {
            val search = E2eFx.findAll<TextField>(view)
                .first { it.promptText?.startsWith("Search merchant") == true }
            assertTrue(!search.accessibleText.isNullOrBlank(), "transaction search field needs an accessible name")

            val combos = E2eFx.findAll<ComboBox<*>>(view)
            assertTrue(combos.isNotEmpty(), "Month/Category/Currency filters should exist")
            val labels = E2eFx.findAll<Label>(view)
            combos.forEach { combo ->
                val ownedLabel = labels.firstOrNull { it.labelFor === combo }
                assertTrue(
                    ownedLabel != null,
                    "filter combo (prompt='${combo.promptText}') should have a Label wired via labelFor"
                )
            }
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
        assertTrue(reachedPlain, "typing a plain 'F' (e.g. into a merchant field) must NOT be swallowed")
    }

    @Test
    fun `transactions table carries an accessible name`() {
        assumeTrue(E2eFx.toolkitAvailable(), "JavaFX toolkit unavailable")
        E2eFx.onFx {
            val table = FinanceTable()
            assertTrue(!table.view.accessibleText.isNullOrBlank(), "transactions table needs an accessible name")
        }
    }

    private fun tx() = Transaction(
        amount = "12.50",
        currency = "USD",
        category = "groceries",
        description = "Corner Store",
        createdAt = "2026-01-01T00:00:00Z",
        merchant = "Corner Store",
        occurredAt = "2026-01-01T00:00:00Z",
        source = "bank-import",
        type = "expense",
    )

    @Test
    fun `row and status-cell accessible summaries name the transaction, not just a color`() {
        assumeTrue(E2eFx.toolkitAvailable(), "JavaFX toolkit unavailable")
        E2eFx.onFx {
            val table = FinanceTable()
            val transaction = tx()

            val summary = table.rowSummary(transaction)
            assertTrue(summary.contains("Corner Store"), "row summary should name the merchant: $summary")
            assertTrue(summary.contains("12.50"), "row summary should include the amount: $summary")

            assertEquals("Ok", table.statusName(RowKind.OK))
            assertEquals("Duplicate", table.statusName(RowKind.DUPLICATE))
            assertEquals("Invalid", table.statusName(RowKind.INVALID))
        }
    }
}
