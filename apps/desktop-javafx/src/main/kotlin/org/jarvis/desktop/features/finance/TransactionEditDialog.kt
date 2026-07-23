package org.jarvis.desktop.features.finance

import javafx.geometry.Insets
import javafx.scene.Node
import javafx.scene.control.Label
import javafx.scene.control.TextField
import javafx.scene.layout.VBox
import javafx.stage.Window
import org.jarvis.desktop.components.ScrollableDialog

/**
 * Builds the finance edit / add form as a [ScrollableDialog] body, replacing the
 * hand-rolled `Dialog<ButtonType>` blocks the review view used to carry.
 *
 * The amount field is gated by the dialog's [ScrollableDialog] validator: a
 * non-parseable [MoneyFormatter] amount vetoes the confirm and reveals the field,
 * so a bad amount can never be saved. The form scrolls (long RU/PL category names
 * wrap) while the confirm/cancel bar stays fixed.
 */
object TransactionEditDialog {

    /** The editable fields shared by the add + edit flows. */
    data class Fields(
        val amount: String,
        val currency: String,
        val category: String,
        val merchant: String,
    )

    const val AMOUNT_PROMPT = "Amount"
    const val CURRENCY_PROMPT = "Currency"
    const val CATEGORY_PROMPT = "Category"
    const val MERCHANT_PROMPT = "Merchant / description"

    /**
     * Build (but do not show) an edit dialog seeded from [initial]. Exposed as a builder so tests
     * can inspect the scene graph + run the validator without entering the blocking modal loop.
     */
    fun buildEdit(
        initial: Fields,
        title: String = "Edit transaction",
        header: String = "Editing ${initial.merchant.ifBlank { "transaction" }}",
        confirmLabel: String = "Save",
        owner: Window? = null,
    ): ScrollableDialog {
        val fields = FormFields(initial)
        return ScrollableDialog.build(
            title = title,
            header = header,
            bodyNode = fields.node,
            confirmLabel = confirmLabel,
            cancelLabel = "Cancel",
            owner = owner,
            validator = fields.validator(),
        )
    }

    /** Read the current field values out of a dialog built by [buildEdit] / [buildAdd]. */
    fun readFields(dialog: ScrollableDialog): Fields = FormFields.read(dialog.body)

    /** Convenience: build the edit dialog, show it modally, and hand back [Fields] only on confirm. */
    fun showEdit(
        initial: Fields,
        title: String = "Edit transaction",
        owner: Window? = null,
        onSave: (Fields) -> Unit,
    ) {
        val dialog = buildEdit(initial, title = title, owner = owner)
        if (dialog.showAndWaitConfirmed()) onSave(readFields(dialog))
    }

    /** Build (but do not show) an add-expense dialog. */
    fun buildAdd(
        initial: Fields = Fields(amount = "", currency = "RUB", category = "", merchant = ""),
        owner: Window? = null,
    ): ScrollableDialog = buildEdit(
        initial = initial,
        title = "Add expense",
        header = "Log a new expense",
        confirmLabel = "Add expense",
        owner = owner,
    )

    /** Convenience: build the add dialog, show it modally, and hand back [Fields] only on confirm. */
    fun showAdd(owner: Window?, onSave: (Fields) -> Unit) {
        val dialog = buildAdd(owner = owner)
        if (dialog.showAndWaitConfirmed()) onSave(readFields(dialog))
    }

    /** The form body + its field accessors, kept together so the validator can reference them. */
    private class FormFields(initial: Fields) {
        val amountField = TextField(initial.amount).apply {
            promptText = AMOUNT_PROMPT
            // Explains WHY a bad value blocks Save/Add expense (see validator() below) — read
            // by AT as a description alongside the field's name.
            accessibleHelp = "Required. Must parse as a number, e.g. 12.50"
        }
        val currencyField = TextField(initial.currency).apply { promptText = CURRENCY_PROMPT }
        val categoryField = TextField(initial.category).apply { promptText = CATEGORY_PROMPT }
        val merchantField = TextField(initial.merchant).apply {
            promptText = MERCHANT_PROMPT
            maxWidth = Double.MAX_VALUE
        }

        val node: VBox = VBox(8.0).apply {
            padding = Insets(4.0)
            children += fieldRow(AMOUNT_PROMPT, amountField)
            children += fieldRow(CURRENCY_PROMPT, currencyField)
            children += fieldRow(CATEGORY_PROMPT, categoryField)
            children += fieldRow(MERCHANT_PROMPT, merchantField)
        }

        /** Returns the amount field when it does not parse as money — that vetoes the confirm. */
        fun validator(): () -> Node? = { if (MoneyFormatter.isValid(amountField.text)) null else amountField }

        /** [label] is wired as [Label.labelFor] so a screen reader announces it as [field]'s name. */
        private fun fieldRow(label: String, field: TextField): VBox = VBox(3.0).apply {
            children += Label(label).apply {
                styleClass += "shell-section-subtitle"
                labelFor = field
            }
            children += field
        }

        companion object {
            /** Recover the four field values from a built dialog body by their prompt text. */
            fun read(body: Node): Fields {
                val byPrompt = collectFields(body).associateBy { it.promptText }
                return Fields(
                    amount = byPrompt[AMOUNT_PROMPT]?.text?.trim().orEmpty(),
                    currency = byPrompt[CURRENCY_PROMPT]?.text?.trim().orEmpty(),
                    category = byPrompt[CATEGORY_PROMPT]?.text?.trim().orEmpty(),
                    merchant = byPrompt[MERCHANT_PROMPT]?.text?.trim().orEmpty(),
                )
            }

            private fun collectFields(node: Node): List<TextField> {
                val out = ArrayList<TextField>()
                fun walk(n: Node) {
                    if (n is TextField) out += n
                    if (n is javafx.scene.Parent) n.childrenUnmodifiable.forEach(::walk)
                }
                walk(node)
                return out
            }
        }
    }
}
