package org.jarvis.desktop.features.finance

import javafx.application.Platform
import javafx.geometry.Insets
import javafx.geometry.Pos
import javafx.scene.Node
import javafx.scene.control.Button
import javafx.scene.control.ComboBox
import javafx.scene.control.Label
import javafx.scene.control.ScrollPane
import javafx.scene.control.TextField
import javafx.scene.input.KeyCode
import javafx.scene.input.KeyEvent
import javafx.scene.layout.BorderPane
import javafx.scene.layout.FlowPane
import javafx.scene.layout.HBox
import javafx.scene.layout.Priority
import javafx.scene.layout.Region
import javafx.scene.layout.VBox
import org.jarvis.desktop.api.ApiClient
import org.jarvis.desktop.components.ScrollableDialog
import org.jarvis.desktop.features.common.ShellPanelSupport
import org.jarvis.desktop.features.finance.FinanceReadModel.FinanceSummary
import org.jarvis.desktop.features.finance.FinanceReadModel.Transaction
import org.jarvis.desktop.shell.DeepLinkTarget
import org.jarvis.desktop.shell.ShellRouteContent
import java.math.BigDecimal
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Finance panel — a virtualized transactions table with a fixed monthly-summary
 * header and primary filters.
 *
 * Container: a fit-to-viewport [ScrollPane] (no scrollbars of its own) wrapping a
 * [BorderPane] so the page never double-scrolls. The TOP region (summary card +
 * filters) is always reachable; the CENTER [FinanceTable] owns row scrolling and
 * grows to fill. See [FinanceTable] for virtualization + responsive column rules.
 *
 * All backend I/O runs on a single worker thread; the FX thread only renders.
 * Constructing the view does no network I/O — loading starts from [onRouteActivated].
 *
 * [readModel] is defaulted for call-compat and injected as a fixture-backed fake in tests.
 */
class FinanceView(
    apiClient: ApiClient,
    private val readModel: FinanceReadModel = FinanceReadModel(apiClient),
) : ScrollPane(), ShellRouteContent, DeepLinkTarget {

    /** Deep-link from the sidebar (Finance → Transactions brings the table filters into focus). */
    override fun applyViewHint(hint: String) {
        if (hint == "transactions") searchField.requestFocus()
    }

    private val worker = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "jarvis-desktop-app-finance").apply { isDaemon = true }
    }
    private val inFlight = AtomicBoolean(false)

    private var allTransactions: List<Transaction> = emptyList()
    private var suppressFilter = false

    private val statusPill = ShellPanelSupport.statusPill("Finance")
    private val statusLabel = ShellPanelSupport.sectionSubtitle("Refresh to load recent transactions.")

    private val summaryTotalsLabel = ShellPanelSupport.sectionSubtitle("No transactions loaded yet.")
    private val summaryMonthLabel = ShellPanelSupport.sectionSubtitle("Monthly summary not loaded.")
    private val summaryRetryButton = Button("Retry monthly summary").apply {
        styleClass += "shell-action-button"
        isVisible = false
        isManaged = false
        setOnAction { loadSummary() }
    }

    private val monthCombo = filterCombo("Month")
    private val categoryCombo = filterCombo("Category")
    private val currencyCombo = filterCombo("Currency")
    private val searchField = TextField().apply {
        promptText = "Search merchant, category, amount…"
        prefColumnCount = 18
        accessibleText = "Search transactions"
    }

    private val refreshButton = Button("Refresh").apply {
        styleClass += "shell-action-button"
        setOnAction { loadAll() }
    }
    private val addButton = Button("Add expense").apply {
        styleClass += "shell-action-button"
        setOnAction { openAddExpense() }
    }

    private val table = FinanceTable(onResolveDuplicate = ::resolveDuplicate)

    init {
        styleClass += "shell-route-scroll"
        styleClass += "shell-finance-view"
        isFitToWidth = true
        isFitToHeight = true
        hbarPolicy = ScrollBarPolicy.NEVER
        vbarPolicy = ScrollBarPolicy.NEVER
        content = buildContent()
        wireFilters()
        installKeyboardShortcuts()
    }

    /** Screen-local Ctrl/Cmd+F — jumps to the transaction search field from anywhere on screen. */
    private fun installKeyboardShortcuts() {
        addEventFilter(KeyEvent.KEY_PRESSED) { event ->
            if (event.isShortcutDown && event.code == KeyCode.F) {
                searchField.requestFocus()
                event.consume()
            }
        }
    }

    override fun onRouteActivated() {
        loadAll()
    }

    override fun onShellShutdown() {
        table.dispose()
        worker.shutdownNow()
    }

    private fun buildContent(): Node {
        val top = VBox(16.0).apply {
            padding = Insets(24.0, 24.0, 12.0, 24.0)
            children += headerRow()
            children += summaryCard()
            children += filtersBar()
        }

        val center = VBox(0.0).apply {
            padding = Insets(0.0, 24.0, 24.0, 24.0)
            children += table.view
            VBox.setVgrow(table.view, Priority.ALWAYS)
        }

        return BorderPane().apply {
            styleClass += "shell-finance-root"
            this.top = top
            this.center = center
        }
    }

    private fun headerRow(): Node = HBox(12.0).apply {
        alignment = Pos.CENTER_LEFT
        children += VBox(4.0).apply {
            children += Label("Finance").apply { styleClass += "shell-page-title" }
            children += Label("Track spending across currencies and review recent transactions.").apply {
                styleClass += "shell-page-subtitle"
                isWrapText = true
            }
        }
        children += spacer()
        children += statusPill
        children += table.columnMenu()
        children += addButton
        children += refreshButton
    }

    private fun summaryCard(): Node = VBox(8.0).apply {
        styleClass += "shell-section-card"
        children += HBox(12.0).apply {
            alignment = Pos.CENTER_LEFT
            children += ShellPanelSupport.sectionTitle("Monthly summary")
            children += spacer()
            children += statusLabel
        }
        children += summaryMonthLabel
        children += summaryTotalsLabel
        children += summaryRetryButton
    }

    private fun filtersBar(): Node = FlowPane(12.0, 10.0).apply {
        styleClass += "shell-finance-filters"
        alignment = Pos.CENTER_LEFT
        children += labelledFilter("Month", monthCombo)
        children += labelledFilter("Category", categoryCombo)
        children += labelledFilter("Currency", currencyCombo)
        children += labelledFilter("Search", searchField)
        children += Button("Clear filters").apply {
            styleClass += "shell-action-button"
            setOnAction { clearFilters() }
        }
    }

    private fun wireFilters() {
        val onChange = { if (!suppressFilter) applyFilter() }
        monthCombo.valueProperty().addListener { _, _, _ -> onChange() }
        categoryCombo.valueProperty().addListener { _, _, _ -> onChange() }
        currencyCombo.valueProperty().addListener { _, _, _ -> onChange() }
        searchField.textProperty().addListener { _, _, _ -> onChange() }
    }

    // ---- loading -------------------------------------------------------------

    private fun loadAll() {
        runAction("Loading transactions…") {
            val transactions = readModel.listTransactions()
            val summary = runCatching { readModel.summarizeMonth() }
            Platform.runLater { onLoaded(transactions, summary) }
        }
    }

    private fun loadSummary() {
        if (!inFlight.compareAndSet(false, true)) return
        summaryRetryButton.isDisable = true
        worker.execute {
            val summary = runCatching { readModel.summarizeMonth() }
            Platform.runLater {
                renderSummary(summary)
                summaryRetryButton.isDisable = false
                inFlight.set(false)
            }
        }
    }

    private fun onLoaded(transactions: List<Transaction>, summary: Result<FinanceSummary>) {
        allTransactions = transactions
        populateFilterOptions(transactions)
        applyFilter()
        renderSummary(summary)
        if (transactions.isEmpty()) {
            statusLabel.text = "No transactions recorded yet."
        }
    }

    private fun populateFilterOptions(transactions: List<Transaction>) {
        suppressFilter = true
        repopulate(monthCombo, FinanceFilter.months(transactions))
        repopulate(categoryCombo, FinanceFilter.categories(transactions))
        repopulate(currencyCombo, FinanceFilter.currencies(transactions))
        suppressFilter = false
    }

    private fun repopulate(combo: ComboBox<String>, options: List<String>) {
        val previous = combo.value
        combo.items.setAll(listOf(ALL) + options)
        combo.value = if (previous != null && previous in combo.items) previous else ALL
    }

    private fun applyFilter() {
        val filtered = FinanceFilter.apply(allTransactions, currentQuery())
        table.setItems(filtered)
        updateClientTotals(filtered)
    }

    private fun currentQuery(): FinanceQuery = FinanceQuery(
        month = monthCombo.value?.takeIf { it != ALL },
        category = categoryCombo.value?.takeIf { it != ALL },
        currency = currencyCombo.value?.takeIf { it != ALL },
        search = searchField.text,
    )

    private fun clearFilters() {
        suppressFilter = true
        monthCombo.value = ALL
        categoryCombo.value = ALL
        currencyCombo.value = ALL
        searchField.clear()
        suppressFilter = false
        applyFilter()
    }

    private fun updateClientTotals(filtered: List<Transaction>) {
        val totals = MoneyFormatter.sumByCurrency(
            filtered,
            currency = { it.currency },
            amount = { it.amount },
        )
        val prefix = if (currentQuery().isEmpty) "Totals" else "Filtered totals"
        summaryTotalsLabel.text = "$prefix (${filtered.size} tx): ${MoneyFormatter.formatTotals(totals)}"
    }

    private fun renderSummary(summary: Result<FinanceSummary>) {
        summary.fold(
            onSuccess = { s ->
                summaryRetryButton.isVisible = false
                summaryRetryButton.isManaged = false
                summaryMonthLabel.text = buildString {
                    append(if (s.month.isBlank()) "This month" else s.month)
                    append(" · income ").append(MoneyFormatter.format(s.totalIncome, s.currency))
                    append(" · expense ").append(MoneyFormatter.format(s.totalExpense, s.currency))
                    append(" · net ").append(MoneyFormatter.format(s.net, s.currency))
                }
            },
            onFailure = {
                summaryMonthLabel.text = "Monthly summary unavailable — showing local totals only."
                summaryRetryButton.isVisible = true
                summaryRetryButton.isManaged = true
            },
        )
    }

    // ---- actions -------------------------------------------------------------

    private fun openAddExpense() {
        TransactionEditDialog.showAdd(scene?.window) { fields ->
            val amount = MoneyFormatter.parse(fields.amount) ?: return@showAdd
            submitAddExpense(amount, fields)
        }
    }

    private fun submitAddExpense(amount: BigDecimal, fields: TransactionEditDialog.Fields) {
        runAction("Saving expense…") {
            readModel.addExpense(
                amount = amount,
                currency = fields.currency.ifBlank { "RUB" },
                category = fields.category.ifBlank { "uncategorized" },
                description = fields.merchant.ifBlank { null },
            )
            val transactions = readModel.listTransactions()
            val summary = runCatching { readModel.summarizeMonth() }
            Platform.runLater { onLoaded(transactions, summary) }
        }
    }

    private fun resolveDuplicate(tx: Transaction) {
        val discarded = ScrollableDialog.confirm(
            title = "Duplicate transaction",
            body = "This looks like a duplicate of an existing expense — same merchant, amount, " +
                "currency and date (${MoneyFormatter.formatRaw(tx.amount, tx.currency)} · " +
                "${FinanceFilter.merchantOf(tx).ifBlank { "unknown merchant" }}).\n\n" +
                "Keep both entries, or discard this copy from the list?",
            confirmLabel = "Discard copy",
            cancelLabel = "Keep both",
            destructive = true,
            owner = scene?.window,
        )
        if (discarded) {
            allTransactions = allTransactions.filterNot { it === tx }
            applyFilter()
        }
    }

    // ---- worker plumbing -----------------------------------------------------

    private fun runAction(progress: String, block: () -> Unit) {
        if (!inFlight.compareAndSet(false, true)) return
        setBusy(true)
        statusPill.text = "Working"
        ShellPanelSupport.applyTone(statusPill, "shell-status-tone-info")
        statusLabel.text = progress

        worker.execute {
            try {
                block()
                Platform.runLater {
                    statusPill.text = "Ready"
                    ShellPanelSupport.applyTone(statusPill, "shell-status-tone-success")
                    if (statusLabel.text == progress) statusLabel.text = "Done."
                    // Background-thread-triggered status change — nudge AT (WCAG 4.1.3).
                    ShellPanelSupport.announce(statusPill)
                    ShellPanelSupport.announce(statusLabel)
                }
            } catch (e: Exception) {
                Platform.runLater {
                    statusPill.text = "Unavailable"
                    ShellPanelSupport.applyTone(statusPill, "shell-status-tone-error")
                    statusLabel.text = e.message ?: "Finance request failed."
                    ShellPanelSupport.announce(statusPill)
                    ShellPanelSupport.announce(statusLabel)
                }
            } finally {
                inFlight.set(false)
                Platform.runLater { setBusy(false) }
            }
        }
    }

    private fun setBusy(busy: Boolean) {
        refreshButton.isDisable = busy
        addButton.isDisable = busy
    }

    // ---- small builders ------------------------------------------------------

    private fun filterCombo(prompt: String): ComboBox<String> = ComboBox<String>().apply {
        promptText = prompt
        items.setAll(ALL)
        value = ALL
        prefWidth = 150.0
        accessibleText = prompt
    }

    /** [label] is already wired as [Label.labelFor] so a screen reader announces it as [control]'s name. */
    private fun labelledFilter(label: String, control: Node): VBox = VBox(3.0).apply {
        children += Label(label).apply {
            styleClass += "shell-section-subtitle"
            labelFor = control
        }
        children += control
    }

    private fun spacer(): Region = Region().also { HBox.setHgrow(it, Priority.ALWAYS) }

    private companion object {
        /** Sentinel for the "no constraint" option in each filter combo. */
        const val ALL = "All"
    }
}
