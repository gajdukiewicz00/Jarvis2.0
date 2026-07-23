package org.jarvis.desktop.features.finance

import javafx.beans.property.ReadOnlyStringWrapper
import javafx.beans.value.ChangeListener
import javafx.geometry.Pos
import javafx.scene.control.CheckMenuItem
import javafx.scene.control.ContentDisplay
import javafx.scene.control.Hyperlink
import javafx.scene.control.Label
import javafx.scene.control.MenuButton
import javafx.scene.control.TableCell
import javafx.scene.control.TableColumn
import javafx.scene.control.TableRow
import javafx.scene.control.TableView
import javafx.scene.control.Tooltip
import javafx.scene.layout.HBox
import org.jarvis.desktop.features.common.ShellPanelSupport
import org.jarvis.desktop.features.finance.FinanceReadModel.Transaction

/**
 * Builds and owns the virtualized [TableView] for the Finance panel — the first
 * TableView in the desktop module.
 *
 * Virtualization: rows are recycled by JavaFX; cell/row factories always SET
 * (never append) their text/graphic/styleClass inside `updateItem`, modelled on
 * [org.jarvis.desktop.palette.CommandPaletteOverlay]'s ListView cell factory, so
 * 10,000 transactions never materialise 10,000 nodes.
 *
 * Responsiveness:
 *  - Always visible: date, merchant/description, amount, currency, status/flags.
 *  - Optional (toggle via the [columnMenu] + auto-collapsed below [NARROW_THRESHOLD]):
 *    source, type, and the import/added metadata.
 *  - At normal widths the constrained resize policy keeps every column inside the
 *    viewport (no horizontal scroll); narrow widths hide optional columns and fall
 *    back to an unconstrained policy that lets a horizontal scrollbar appear.
 *  - Truncated cells always carry a [Tooltip] with the full value (crucial for long
 *    merchant/category names and long RU/PL text).
 *
 * Invalid rows get a warning tone but stay readable; duplicate rows get a clear
 * marker plus a "Resolve" action wired to [onResolveDuplicate].
 */
class FinanceTable(
    private val onResolveDuplicate: (Transaction) -> Unit = {},
) {
    val view: TableView<Transaction> = TableView<Transaction>().apply {
        styleClass += "finance-table"
        placeholder = Label("No transactions match the current filters.").apply {
            styleClass += "shell-placeholder-body"
        }
        columnResizePolicy = TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN
        accessibleText = "Transactions table"
    }

    private var duplicateKeys: Set<String> = emptySet()
    private var narrow: Boolean = false

    private val optionalColumns: List<OptionalColumn>
    private val widthListener: ChangeListener<Number>

    init {
        val date = truncatingColumn("Date", 120.0) { FinanceFilter.dateOf(it).ifBlank { "—" } }
        val merchant = truncatingColumn("Merchant / description", 240.0) {
            FinanceFilter.merchantOf(it).ifBlank { "—" }
        }
        val category = truncatingColumn("Category", 150.0) { it.category.ifBlank { "—" } }
        val amount = amountColumn()
        val currency = truncatingColumn("Cur.", 80.0) { it.currency.ifBlank { "—" } }
        val flags = flagsColumn()

        // Optional / lower-priority columns — collapsed first at narrow widths.
        val source = truncatingColumn("Source", 120.0) { it.source.ifBlank { "—" } }
        val type = truncatingColumn("Type", 110.0) { it.type.ifBlank { "—" } }
        val added = truncatingColumn("Added", 150.0) { it.createdAt.ifBlank { "—" } }

        view.columns.setAll(date, merchant, category, amount, currency, flags, source, type, added)

        optionalColumns = listOf(
            OptionalColumn(source, defaultVisible = false),
            OptionalColumn(type, defaultVisible = false),
            OptionalColumn(added, defaultVisible = false),
        )
        optionalColumns.forEach { it.column.isVisible = it.desired }

        view.setRowFactory { classifyingRowFactory() }

        widthListener = ChangeListener { _, _, width -> applyResponsive(width.toDouble()) }
        view.widthProperty().addListener(widthListener)
    }

    /** Bind items (recomputing duplicate keys) — the single virtualization entry point. */
    fun setItems(list: List<Transaction>) {
        duplicateKeys = FinanceRowClassifier.duplicateKeys(list)
        view.items.setAll(list)
        view.refresh() // re-evaluate row styling against the new duplicate set
    }

    /** A "Columns" menu of checkboxes for the optional columns. */
    fun columnMenu(): MenuButton = MenuButton("Columns").apply {
        styleClass += "shell-action-button"
        optionalColumns.forEach { optional ->
            items += CheckMenuItem(optional.column.text).apply {
                isSelected = optional.desired
                setOnAction {
                    optional.desired = isSelected
                    refreshColumnVisibility()
                }
            }
        }
    }

    /** Collapse optional columns (and enable an h-scroll fallback) below [NARROW_THRESHOLD]. */
    fun applyResponsive(width: Double) {
        // width <= 0 means "unknown / not laid out yet" — treat as wide, never collapse blindly.
        val isNarrow = width >= 1.0 && width < NARROW_THRESHOLD
        if (isNarrow == narrow) return
        narrow = isNarrow
        view.columnResizePolicy =
            if (narrow) TableView.UNCONSTRAINED_RESIZE_POLICY else TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN
        refreshColumnVisibility()
    }

    private fun refreshColumnVisibility() {
        optionalColumns.forEach { it.column.isVisible = it.desired && !narrow }
    }

    /** Remove listeners so the view can be garbage-collected on shell shutdown. */
    fun dispose() {
        view.widthProperty().removeListener(widthListener)
    }

    // ---- columns -------------------------------------------------------------

    private fun truncatingColumn(
        title: String,
        prefWidth: Double,
        value: (Transaction) -> String,
    ): TableColumn<Transaction, String> = TableColumn<Transaction, String>(title).apply {
        this.prefWidth = prefWidth
        setCellValueFactory { ReadOnlyStringWrapper(value(it.value)) }
        setCellFactory {
            object : TableCell<Transaction, String>() {
                override fun updateItem(item: String?, empty: Boolean) {
                    super.updateItem(item, empty)
                    if (empty || item == null) {
                        text = null
                        tooltip = null
                        return
                    }
                    text = truncate(item, MAX_CELL_CHARS)
                    tooltip = if (needsTooltip(item, MAX_CELL_CHARS)) Tooltip(item) else null
                }
            }
        }
    }

    private fun amountColumn(): TableColumn<Transaction, String> =
        TableColumn<Transaction, String>("Amount").apply {
            prefWidth = 130.0
            styleClass += "finance-col-amount"
            setCellValueFactory { ReadOnlyStringWrapper(MoneyFormatter.formatAmount(it.value.amount)) }
            setCellFactory {
                object : TableCell<Transaction, String>() {
                    override fun updateItem(item: String?, empty: Boolean) {
                        super.updateItem(item, empty)
                        text = if (empty) null else item
                        alignment = Pos.CENTER_RIGHT
                        val rowItem = tableRow?.item as? Transaction
                        val invalid = !empty && rowItem != null && FinanceRowClassifier.isInvalid(rowItem)
                        // A raw fallback (unparseable amount) is worth a tooltip explaining why.
                        tooltip = if (invalid) Tooltip("Unparseable amount — shown as received") else null
                    }
                }
            }
        }

    /** Status/flags column: a tone pill plus a "Resolve" action for duplicates. */
    private fun flagsColumn(): TableColumn<Transaction, Transaction> =
        TableColumn<Transaction, Transaction>("Status").apply {
            prefWidth = 150.0
            isSortable = false
            setCellValueFactory { javafx.beans.property.ReadOnlyObjectWrapper(it.value) }
            setCellFactory {
                object : TableCell<Transaction, Transaction>() {
                    override fun updateItem(item: Transaction?, empty: Boolean) {
                        super.updateItem(item, empty)
                        if (empty || item == null) {
                            graphic = null
                            text = null
                            accessibleText = null
                            return
                        }
                        val kind = FinanceRowClassifier.classify(item, duplicateKeys)
                        contentDisplay = ContentDisplay.GRAPHIC_ONLY
                        graphic = flagGraphic(item, kind)
                        // GRAPHIC_ONLY means `text` stays null, so without this a screen
                        // reader announces nothing for this cell — the tone pill inside the
                        // graphic is a Label, but TableCell itself does not forward a
                        // child Labeled's text as its own accessible name.
                        accessibleText = "Status: ${statusName(kind)}"
                    }
                }
            }
        }

    private fun flagGraphic(tx: Transaction, kind: RowKind): HBox {
        val row = HBox(6.0).apply { alignment = Pos.CENTER_LEFT }
        when (kind) {
            RowKind.OK -> row.children += tonePill("OK", "shell-status-tone-success")
            RowKind.REVIEW -> row.children += tonePill("Review", "shell-status-tone-info")
            RowKind.INVALID -> row.children += tonePill("Invalid", "shell-status-tone-warning")
            RowKind.DUPLICATE -> {
                row.children += tonePill("Duplicate", "shell-status-tone-error")
                row.children += Hyperlink("Resolve").apply {
                    styleClass += "finance-resolve-link"
                    // Plain "Resolve" repeats identically across every duplicate row; a
                    // screen reader user tabbing through the table cannot tell them apart.
                    accessibleText = "Resolve duplicate: ${rowSummary(tx)}"
                    setOnAction { onResolveDuplicate(tx) }
                }
            }
        }
        return row
    }

    private fun tonePill(text: String, tone: String): Label =
        ShellPanelSupport.statusPill(text).also { ShellPanelSupport.applyTone(it, tone) }

    // internal (not private): lets accessibility tests assert on the exact accessibleText
    // strings without realizing a virtualized TableCell/TableRow skin under headless Monocle.
    internal fun statusName(kind: RowKind): String = kind.name.lowercase().replaceFirstChar(Char::titlecase)

    internal fun rowSummary(tx: Transaction): String =
        "${FinanceFilter.merchantOf(tx).ifBlank { "unknown merchant" }}, ${MoneyFormatter.formatRaw(tx.amount, tx.currency)}"

    private fun classifyingRowFactory(): TableRow<Transaction> = object : TableRow<Transaction>() {
        override fun updateItem(item: Transaction?, empty: Boolean) {
            super.updateItem(item, empty)
            styleClass.removeAll(ROW_TONE_CLASSES)
            if (empty || item == null) {
                accessibleText = null
                return
            }
            val kind = FinanceRowClassifier.classify(item, duplicateKeys)
            when (kind) {
                RowKind.INVALID -> styleClass += "finance-row-invalid"
                RowKind.DUPLICATE -> styleClass += "finance-row-duplicate"
                RowKind.REVIEW -> styleClass += "finance-row-review"
                RowKind.OK -> {}
            }
            // Row-level summary so arrowing through the table announces one coherent name
            // per transaction instead of relying entirely on per-column cell reading order.
            accessibleText = "${FinanceFilter.dateOf(item).ifBlank { "no date" }}, ${rowSummary(item)}, " +
                "status ${statusName(kind)}"
        }
    }

    private class OptionalColumn(val column: TableColumn<Transaction, *>, defaultVisible: Boolean) {
        var desired: Boolean = defaultVisible
    }

    companion object {
        /** Below this table width, optional columns collapse and h-scroll becomes the fallback. */
        const val NARROW_THRESHOLD = 720.0

        /** Cells longer than this are ellipsized and given a full-value tooltip. */
        const val MAX_CELL_CHARS = 28

        private const val ELLIPSIS = "…"

        private val ROW_TONE_CLASSES = listOf(
            "finance-row-invalid", "finance-row-duplicate", "finance-row-review",
        )

        /** Ellipsize [text] to at most [max] characters (keeps room for the ellipsis). */
        fun truncate(text: String, max: Int): String =
            if (text.length <= max) text else text.take((max - 1).coerceAtLeast(1)) + ELLIPSIS

        /** True when [text] would be truncated and therefore needs a tooltip. */
        fun needsTooltip(text: String, max: Int): Boolean = text.length > max
    }
}
