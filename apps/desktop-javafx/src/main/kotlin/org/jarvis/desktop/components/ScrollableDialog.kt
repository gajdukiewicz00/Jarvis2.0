package org.jarvis.desktop.components

import javafx.event.ActionEvent
import javafx.geometry.Insets
import javafx.geometry.Rectangle2D
import javafx.scene.Node
import javafx.scene.control.Button
import javafx.scene.control.ButtonBar
import javafx.scene.control.ButtonType
import javafx.scene.control.Dialog
import javafx.scene.control.DialogPane
import javafx.scene.control.Label
import javafx.scene.control.ScrollPane
import javafx.scene.input.KeyCode
import javafx.scene.input.KeyEvent
import javafx.scene.layout.Region
import javafx.scene.layout.VBox
import javafx.stage.Modality
import javafx.stage.Screen
import javafx.stage.Window

/**
 * One reusable confirmation surface for the desktop shell, replacing the ad-hoc
 * `Dialog<ButtonType>` blocks scattered across feature views.
 *
 * Structure (all three regions are laid out by [DialogPane], so they never overlap):
 *  - **Fixed header** — [DialogPane.header]; the title/prompt that always stays put.
 *  - **Scrollable body** — a [ScrollPane] (`fitToWidth`, vbar `AS_NEEDED`) whose height is
 *    capped to a fraction of the active [Screen]'s work area, so long localized copy
 *    (Russian / Polish, which run much longer than English) wraps and scrolls instead of
 *    pushing the footer off the bottom of the display — even at 200% desktop scaling.
 *  - **Fixed footer** — the [DialogPane] button bar (primary confirm + secondary cancel),
 *    which is a sibling of the content and therefore can NEVER be pushed off-screen by a
 *    tall body. The confirm button carries the design-system action class; a destructive
 *    confirm additionally carries `shell-action-button-danger` and is deliberately NOT the
 *    default button, so an accidental Enter cannot trigger it.
 *
 * Safety semantics:
 *  - A `destructive` (a.k.a. `requireExplicit`) dialog swallows Escape and window-close
 *    requests, forcing the owner to make an explicit Confirm/Cancel choice. A safe dialog
 *    keeps the normal Escape-to-cancel behaviour.
 *  - Initial focus is placed on the SAFE button (Cancel for destructive, Confirm otherwise),
 *    and modality keeps the keyboard trapped inside the dialog.
 *  - An optional [validator] gates the confirm button: if it reports an invalid [Node], the
 *    close is vetoed and that node is scrolled into view and focused.
 *
 * Built on the same `Dialog<ButtonType>` + `showAndWait()` primitive the project already uses
 * (see the former per-view `confirmSecurityCriticalAction` helpers), so call-site semantics
 * ("returns true only on explicit confirm") are unchanged.
 */
class ScrollableDialog private constructor(
    val dialog: Dialog<ButtonType>,
    val scrollPane: ScrollPane,
    /** The container the body text/node lives inside — this is the [ScrollPane]'s content. */
    val body: Region,
    val confirmType: ButtonType,
    val cancelType: ButtonType,
    val destructive: Boolean,
    val requireExplicit: Boolean,
    /** The button that receives focus (and is the default) when the dialog opens. */
    val defaultFocusButtonType: ButtonType,
    private val validator: (() -> Node?)?,
) {
    val dialogPane: DialogPane get() = dialog.dialogPane
    val confirmButton: Button? get() = dialogPane.lookupButton(confirmType) as? Button
    val cancelButton: Button? get() = dialogPane.lookupButton(cancelType) as? Button

    /**
     * Shows the dialog modally, blocking the JavaFX Application Thread until the owner chooses.
     * Returns `true` only when the explicit confirm button was pressed (Escape / cancel / window
     * close all yield `false`), matching the prior per-view confirm helpers.
     */
    fun showAndWaitConfirmed(): Boolean =
        dialog.showAndWait().orElse(cancelType) == confirmType

    /**
     * Runs the optional [validator]. When it returns a non-null [Node] the dialog is considered
     * invalid: that node is scrolled into view inside the body and focused, and this returns
     * `false`. With no validator (or a null result) it returns `true`.
     */
    fun validateAndReveal(): Boolean {
        val invalid = validator?.invoke() ?: return true
        revealInScrollPane(scrollPane, invalid)
        invalid.requestFocus()
        return false
    }

    companion object {
        /** Body height is capped to this fraction of the active screen's visual (work-area) height. */
        const val MAX_HEIGHT_FRACTION = 0.8

        /** Rough allowance for the fixed header + button bar + insets when sizing the scroll body. */
        private const val RESERVED_CHROME_HEIGHT = 180.0

        /** Never shrink the scrollable body below this, even on very small displays. */
        private const val MIN_BODY_HEIGHT = 140.0

        /** A comfortable initial viewport height, still clamped by [maxBodyHeightFor]. */
        private const val PREFERRED_VIEWPORT_HEIGHT = 260.0

        private const val BODY_SPACING = 10.0

        /** Fallback bounds if no screen is reported (should not happen outside odd headless setups). */
        private val FALLBACK_BOUNDS = Rectangle2D(0.0, 0.0, 1920.0, 1080.0)

        /** The maximum overall dialog height for the screen [owner] sits on (80% of the work area). */
        fun maxDialogHeightFor(owner: Window?): Double = visualBoundsFor(owner).height * MAX_HEIGHT_FRACTION

        /** The maximum height of the SCROLLABLE body, leaving room for the fixed header + footer. */
        fun maxBodyHeightFor(owner: Window?): Double =
            (maxDialogHeightFor(owner) - RESERVED_CHROME_HEIGHT).coerceAtLeast(MIN_BODY_HEIGHT)

        /**
         * Builds (but does NOT show) a configured [ScrollableDialog]. Must be called on the FX
         * thread. Exposed separately from [confirm] so tests can inspect the scene graph without
         * entering the blocking `showAndWait()` modal loop (which never returns headlessly).
         *
         * Provide exactly one of [bodyText] / [bodyNode].
         */
        fun build(
            title: String,
            bodyText: String? = null,
            bodyNode: Node? = null,
            header: String? = null,
            confirmLabel: String = "Confirm",
            cancelLabel: String = "Cancel",
            destructive: Boolean = false,
            requireExplicit: Boolean = destructive,
            owner: Window? = null,
            validator: (() -> Node?)? = null,
        ): ScrollableDialog {
            val dialog = Dialog<ButtonType>()
            dialog.title = title
            dialog.initModality(Modality.APPLICATION_MODAL)
            owner?.let(dialog::initOwner)

            val pane = dialog.dialogPane
            applyStylesheets(pane)
            pane.styleClass += "scrollable-dialog"
            pane.header = buildHeader(header ?: title)

            val bodyRegion = buildBody(bodyText, bodyNode)
            val scroll = buildScroll(bodyRegion, owner)
            pane.content = scroll
            pane.maxHeight = maxDialogHeightFor(owner)

            val confirmType = ButtonType(confirmLabel, ButtonBar.ButtonData.OK_DONE)
            val cancelType = ButtonType(cancelLabel, ButtonBar.ButtonData.CANCEL_CLOSE)
            pane.buttonTypes.setAll(confirmType, cancelType)

            val defaultFocusButtonType = if (destructive) cancelType else confirmType
            configureButtons(pane, scroll, confirmType, cancelType, destructive, validator)
            installEscapePolicy(dialog, pane, requireExplicit)
            dialog.setOnShown {
                (pane.lookupButton(defaultFocusButtonType) as? Button)?.requestFocus()
            }

            return ScrollableDialog(
                dialog = dialog,
                scrollPane = scroll,
                body = bodyRegion,
                confirmType = confirmType,
                cancelType = cancelType,
                destructive = destructive,
                requireExplicit = requireExplicit,
                defaultFocusButtonType = defaultFocusButtonType,
                validator = validator,
            )
        }

        /**
         * Convenience: build + show a text-body confirmation, running [onConfirm] and returning
         * `true` only if the owner explicitly confirmed. Mirrors the old `confirmSecurityCriticalAction`
         * call shape. Must be called on the FX thread.
         */
        fun confirm(
            title: String,
            body: String,
            confirmLabel: String = "Confirm",
            destructive: Boolean = false,
            header: String? = null,
            cancelLabel: String = "Cancel",
            requireExplicit: Boolean = destructive,
            owner: Window? = null,
            onConfirm: () -> Unit = {},
        ): Boolean = showConfirmed(
            build(
                title = title,
                bodyText = body,
                header = header,
                confirmLabel = confirmLabel,
                cancelLabel = cancelLabel,
                destructive = destructive,
                requireExplicit = requireExplicit,
                owner = owner,
            ),
            onConfirm,
        )

        /** Node-body overload of [confirm] (e.g. a small form), with optional field [validator]. */
        fun confirm(
            title: String,
            body: Node,
            confirmLabel: String = "Confirm",
            destructive: Boolean = false,
            header: String? = null,
            cancelLabel: String = "Cancel",
            requireExplicit: Boolean = destructive,
            owner: Window? = null,
            validator: (() -> Node?)? = null,
            onConfirm: () -> Unit = {},
        ): Boolean = showConfirmed(
            build(
                title = title,
                bodyNode = body,
                header = header,
                confirmLabel = confirmLabel,
                cancelLabel = cancelLabel,
                destructive = destructive,
                requireExplicit = requireExplicit,
                owner = owner,
                validator = validator,
            ),
            onConfirm,
        )

        private fun showConfirmed(dialog: ScrollableDialog, onConfirm: () -> Unit): Boolean {
            val confirmed = dialog.showAndWaitConfirmed()
            if (confirmed) onConfirm()
            return confirmed
        }

        private fun buildHeader(text: String): Node = VBox(6.0).apply {
            styleClass += "scrollable-dialog-header"
            padding = Insets(16.0, 20.0, 12.0, 20.0)
            children += Label(text).apply {
                styleClass += "shell-section-title"
                isWrapText = true
            }
        }

        private fun buildBody(bodyText: String?, bodyNode: Node?): Region = VBox(BODY_SPACING).apply {
            styleClass += "scrollable-dialog-body"
            padding = Insets(4.0, 20.0, 16.0, 20.0)
            children += when {
                bodyNode != null -> bodyNode
                else -> Label(bodyText.orEmpty()).apply {
                    styleClass += "shell-section-subtitle"
                    isWrapText = true
                    maxWidth = Double.MAX_VALUE
                }
            }
        }

        private fun buildScroll(bodyRegion: Region, owner: Window?): ScrollPane = ScrollPane(bodyRegion).apply {
            styleClass += "scrollable-dialog-scroll"
            isFitToWidth = true
            hbarPolicy = ScrollPane.ScrollBarPolicy.NEVER
            vbarPolicy = ScrollPane.ScrollBarPolicy.AS_NEEDED
            val maxBody = maxBodyHeightFor(owner)
            maxHeight = maxBody
            prefViewportHeight = minOf(maxBody, PREFERRED_VIEWPORT_HEIGHT)
        }

        private fun configureButtons(
            pane: DialogPane,
            scroll: ScrollPane,
            confirmType: ButtonType,
            cancelType: ButtonType,
            destructive: Boolean,
            validator: (() -> Node?)?,
        ) {
            (pane.lookupButton(confirmType) as? Button)?.apply {
                styleClass += "shell-action-button"
                if (destructive) {
                    styleClass += "shell-action-button-danger"
                    // Never let a destructive action be the default (Enter) button.
                    isDefaultButton = false
                } else {
                    styleClass += "shell-action-button-primary"
                    isDefaultButton = true
                }
                if (validator != null) {
                    addEventFilter(ActionEvent.ACTION) { event ->
                        val invalid = validator()
                        if (invalid != null) {
                            event.consume() // veto the close
                            revealInScrollPane(scroll, invalid)
                            invalid.requestFocus()
                        }
                    }
                }
            }
            (pane.lookupButton(cancelType) as? Button)?.apply {
                styleClass += "shell-action-button"
                // For destructive dialogs the safe (cancel) button is the default landing spot.
                if (destructive) isDefaultButton = true
            }
        }

        /**
         * When [requireExplicit] is set, consume Escape (filter, so it runs before the DialogPane's
         * built-in Escape-to-cancel accelerator) and veto window-close requests. Button presses close
         * through the result mechanism, not a close request, so Confirm/Cancel still work.
         */
        private fun installEscapePolicy(dialog: Dialog<ButtonType>, pane: DialogPane, requireExplicit: Boolean) {
            if (!requireExplicit) return
            pane.addEventFilter(KeyEvent.KEY_PRESSED) { event ->
                if (event.code == KeyCode.ESCAPE) event.consume()
            }
            dialog.setOnCloseRequest { it.consume() }
        }

        private fun applyStylesheets(pane: DialogPane) {
            listOf("/css/shell.css", "/css/jarvis-design.css").forEach { path ->
                ScrollableDialog::class.java.getResource(path)?.toExternalForm()?.let { url ->
                    if (url !in pane.stylesheets) pane.stylesheets += url
                }
            }
        }

        /** Scroll [scroll] so [node] is within the viewport. No-op when nothing overflows. */
        private fun revealInScrollPane(scroll: ScrollPane, node: Node) {
            val content = scroll.content ?: return
            val viewportHeight = scroll.viewportBounds.height
            val contentHeight = content.boundsInLocal.height
            if (viewportHeight <= 0.0 || contentHeight <= viewportHeight) return
            val nodeInContent = content.sceneToLocal(node.localToScene(node.boundsInLocal)) ?: return
            val target = nodeInContent.minY / (contentHeight - viewportHeight)
            scroll.vvalue = target.coerceIn(0.0, 1.0)
        }

        private fun visualBoundsFor(owner: Window?): Rectangle2D {
            if (owner != null) {
                val x = owner.x
                val y = owner.y
                val w = owner.width
                val h = owner.height
                if (x.isFinite() && y.isFinite() && w.isFinite() && h.isFinite() && w > 0.0 && h > 0.0) {
                    Screen.getScreensForRectangle(x, y, w, h).firstOrNull()?.let { return it.visualBounds }
                }
            }
            return Screen.getPrimary()?.visualBounds ?: FALLBACK_BOUNDS
        }
    }
}
