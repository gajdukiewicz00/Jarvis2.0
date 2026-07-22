package org.jarvis.desktop.components

import javafx.geometry.Insets
import javafx.geometry.Pos
import javafx.scene.control.Button
import javafx.scene.control.Label
import javafx.scene.layout.HBox
import javafx.scene.layout.Priority
import javafx.scene.layout.Region
import org.jarvis.desktop.features.common.ShellPanelSupport

/**
 * Reusable sticky action bar for a [ScrollableFormPage] footer.
 *
 * Left: honest status indicators — an unsaved-changes pill, a restart-required
 * pill (hidden until needed), and a transient status pill (saving / saved /
 * validation-error / backend-error). Right: a primary action ([primaryButton],
 * e.g. Save/Apply) and an optional secondary action ([secondaryButton], e.g.
 * Cancel/Revert).
 *
 * All visuals reuse existing design-system tokens (`shell-section-card`,
 * `shell-status-pill` + `shell-status-tone-*`, `shell-action-button*`), so the
 * footer matches the shell without any bespoke styling. Because it is placed in
 * the [BorderPane.bottom] of a [ScrollableFormPage], it never scrolls off.
 */
class StickyActionFooter(
    primaryText: String,
    secondaryText: String? = null
) : HBox(12.0) {

    val primaryButton: Button = Button(primaryText).apply {
        styleClass += "shell-action-button-primary"
    }

    val secondaryButton: Button? = secondaryText?.let { label ->
        Button(label).apply { styleClass += "shell-action-button" }
    }

    private val unsavedIndicator = ShellPanelSupport.statusPill(UNCHANGED_TEXT)
    private val restartIndicator = ShellPanelSupport.statusPill(RESTART_TEXT).apply {
        isVisible = false
        isManaged = false
    }
    private val statusPill = ShellPanelSupport.statusPill("").apply {
        isWrapText = true
        isVisible = false
        isManaged = false
    }

    init {
        styleClass += "shell-section-card"
        styleClass += "shell-form-footer"
        alignment = Pos.CENTER_LEFT
        padding = Insets(12.0, 24.0, 12.0, 24.0)

        val indicators = HBox(8.0, unsavedIndicator, restartIndicator).apply {
            alignment = Pos.CENTER_LEFT
        }
        val statusRegion = HBox(12.0, indicators, statusPill).apply {
            alignment = Pos.CENTER_LEFT
        }
        val spacer = Region().also { HBox.setHgrow(it, Priority.ALWAYS) }
        val actions = HBox(12.0).apply {
            alignment = Pos.CENTER_RIGHT
            secondaryButton?.let { children += it }
            children += primaryButton
        }
        children.addAll(statusRegion, spacer, actions)

        showUnchanged()
    }

    fun onPrimary(action: () -> Unit) {
        primaryButton.setOnAction { action() }
    }

    fun onSecondary(action: () -> Unit) {
        secondaryButton?.setOnAction { action() }
    }

    /** No pending edits. */
    fun showUnchanged() {
        setUnsaved(false)
        clearStatus()
        primaryButton.isDisable = false
    }

    /** Edits differ from the last saved values. */
    fun showUnsaved() {
        setUnsaved(true)
        clearStatus()
        primaryButton.isDisable = false
    }

    /** A save is in flight; the primary action is disabled until it resolves. */
    fun showSaving() {
        setStatus("Saving changes", "shell-status-tone-info")
        primaryButton.isDisable = true
    }

    /** A save succeeded. Unsaved state clears. */
    fun showSaved() {
        setUnsaved(false)
        setStatus("Saved", "shell-status-tone-success")
        primaryButton.isDisable = false
    }

    /** Client-side validation rejected the form; edits remain pending. */
    fun showValidationError(message: String) {
        setStatus(message, "shell-status-tone-error")
        primaryButton.isDisable = false
    }

    /** The backend rejected or failed the save; edits remain pending. */
    fun showBackendError(message: String) {
        setStatus(message, "shell-status-tone-error")
        primaryButton.isDisable = false
    }

    /** Toggle the persistent restart-recommended indicator. */
    fun setRestartRequired(required: Boolean) {
        restartIndicator.isVisible = required
        restartIndicator.isManaged = required
    }

    private fun setUnsaved(dirty: Boolean) {
        if (dirty) {
            unsavedIndicator.text = UNSAVED_TEXT
            ShellPanelSupport.applyTone(unsavedIndicator, "shell-status-tone-warning")
        } else {
            unsavedIndicator.text = UNCHANGED_TEXT
            ShellPanelSupport.applyTone(unsavedIndicator, "shell-status-tone-muted")
        }
    }

    private fun setStatus(message: String, toneClass: String) {
        statusPill.text = message
        ShellPanelSupport.applyTone(statusPill, toneClass)
        statusPill.isVisible = true
        statusPill.isManaged = true
    }

    private fun clearStatus() {
        statusPill.text = ""
        statusPill.isVisible = false
        statusPill.isManaged = false
    }

    private companion object {
        const val UNCHANGED_TEXT = "No unsaved changes"
        const val UNSAVED_TEXT = "Unsaved changes"
        const val RESTART_TEXT = "Restart recommended"
    }
}
