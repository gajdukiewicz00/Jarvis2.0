package org.jarvis.desktop.features.diagnostics

import javafx.application.Platform
import javafx.geometry.Insets
import javafx.geometry.Pos
import javafx.scene.AccessibleAttribute
import javafx.scene.Node
import javafx.scene.control.Button
import javafx.scene.control.Label
import javafx.scene.control.ScrollPane
import javafx.scene.control.TitledPane
import javafx.scene.layout.HBox
import javafx.scene.layout.Priority
import javafx.scene.layout.Region
import javafx.scene.layout.VBox
import org.jarvis.desktop.api.ApiClient
import org.jarvis.desktop.features.status.StatusLevel
import org.jarvis.desktop.shell.ShellRouteContent
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Diagnostics as two clear levels:
 *
 *  - PRIMARY (always visible): one honest readiness headline + pill (shared
 *    [StatusLevel] tones; PROTECTED renders info, never green), a concise list of
 *    degraded areas each with a recommended action, the last-checked time and a
 *    Retry button. No raw stack traces here.
 *  - ADVANCED (a collapsed [TitledPane]): the full technical breakdown — per
 *    service, HTTP/auth state, dependencies, reasons and raw error text — owned
 *    by [DiagnosticsAdvancedSections].
 *
 * The off-FX refresh pattern, 10s auto-refresh and route lifecycle are preserved
 * from the previous observation-first design, as is the strict separation of the
 * launcher/runtime health model from the desktop endpoint usability model.
 *
 * @param apiClient the shell-resolved client (call-compat: this is the only
 *   required argument, matching every other route wiring).
 */
class DiagnosticsView(
    apiClient: ApiClient
) : ScrollPane(), ShellRouteContent {

    private val readModel = DiagnosticsReadModel(apiClient)
    private val advanced = DiagnosticsAdvancedSections()

    private val refreshExecutor = Executors.newSingleThreadScheduledExecutor { runnable ->
        Thread(runnable, "jarvis-desktop-app-diagnostics").apply { isDaemon = true }
    }
    private val refreshInFlight = AtomicBoolean(false)
    private val timeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss").withZone(ZoneId.systemDefault())

    private val updatedLabel = Label("Waiting for diagnostics snapshot")
    private val refreshButton = Button("Refresh")
    private val retryButton = Button("Retry")

    private val readinessPill = Label("Checking readiness").apply {
        styleClass.addAll("shell-status-pill", "diagnostics-status-pill", "shell-status-tone-muted")
    }
    private val readinessHeadline = Label("Diagnostics are still settling").apply {
        styleClass += "diagnostics-readiness-headline"
        isWrapText = true
    }
    private val lastCheckedLabel = Label("Not yet checked").apply {
        styleClass += "diagnostics-readiness-checked"
    }
    private val attentionContainer = VBox(10.0).apply { styleClass += "diagnostics-readiness-areas" }

    private var refreshTask: ScheduledFuture<*>? = null

    init {
        styleClass += "shell-route-scroll"
        styleClass += "diagnostics-scroll"
        isFitToWidth = true
        hbarPolicy = ScrollPane.ScrollBarPolicy.NEVER
        vbarPolicy = ScrollPane.ScrollBarPolicy.AS_NEEDED
        loadStylesheet()
        content = buildContent()

        refreshButton.setOnAction { refreshNow() }
        retryButton.setOnAction { refreshNow() }
    }

    override fun onRouteActivated() {
        refreshNow()
        startAutoRefresh()
    }

    override fun onRouteDeactivated() {
        stopAutoRefresh()
    }

    override fun onShellShutdown() {
        stopAutoRefresh()
        refreshExecutor.shutdownNow()
    }

    private fun buildContent(): Node {
        val header = HBox(12.0).apply {
            alignment = Pos.CENTER_LEFT
            children += VBox(4.0).apply {
                children += Label("Diagnostics").apply { styleClass += "shell-page-title" }
                children += Label(
                    "Launcher/runtime health and desktop endpoint usability stay separate here. " +
                        "This screen is observation-first by design."
                ).apply {
                    styleClass += "diagnostics-note"
                    isWrapText = true
                }
            }
            children += grow()
            children += updatedLabel.apply { styleClass += "diagnostics-updated-label" }
            children += refreshButton.apply { styleClass += "shell-action-button" }
        }

        val advancedPane = TitledPane("Advanced details", advanced.node).apply {
            styleClass += "diagnostics-advanced-pane"
            isExpanded = false
            isAnimated = false
        }

        return VBox(18.0).apply {
            styleClass += "shell-diagnostics-view"
            padding = Insets(24.0)
            children.addAll(header, buildReadinessBand(), advancedPane)
        }
    }

    private fun buildReadinessBand(): VBox {
        val topRow = HBox(12.0).apply {
            alignment = Pos.CENTER_LEFT
            children += readinessPill
            children += readinessHeadline
            children += grow()
            children += lastCheckedLabel
            children += retryButton.apply { styleClass += "shell-action-button" }
        }

        return VBox(12.0).apply {
            styleClass += "shell-section-card"
            styleClass += "diagnostics-readiness-band"
            children += Label("Overall readiness").apply { styleClass += "diagnostics-summary-title" }
            children += topRow
            children += attentionContainer
        }
    }

    private fun refreshNow() {
        if (!refreshInFlight.compareAndSet(false, true)) {
            return
        }
        Platform.runLater {
            refreshButton.isDisable = true
            retryButton.isDisable = true
            updatedLabel.text = "Refreshing diagnostics..."
        }
        refreshExecutor.execute {
            try {
                val snapshot = readModel.refresh()
                Platform.runLater { render(snapshot) }
            } catch (e: Exception) {
                Platform.runLater { renderFailure(e) }
            } finally {
                refreshInFlight.set(false)
                Platform.runLater {
                    refreshButton.isDisable = false
                    retryButton.isDisable = false
                }
            }
        }
    }

    private fun startAutoRefresh() {
        stopAutoRefresh()
        refreshTask = refreshExecutor.scheduleAtFixedRate({ refreshNow() }, 10, 10, TimeUnit.SECONDS)
    }

    private fun stopAutoRefresh() {
        refreshTask?.cancel(false)
        refreshTask = null
    }

    private fun render(snapshot: DiagnosticsReadModel.Snapshot) {
        updatedLabel.text = "Updated ${timeFormatter.format(snapshot.refreshedAt)}"
        lastCheckedLabel.text = "Last checked ${timeFormatter.format(snapshot.refreshedAt)}"

        val report = DiagnosticsReadiness.evaluate(snapshot.runtime, snapshot.endpoints, snapshot.logPreviews)
        renderReadiness(report)
        advanced.render(snapshot)
    }

    private fun renderFailure(error: Exception) {
        // Primary band flags staleness WITHOUT any raw error text; the technical
        // detail (stack trace) is routed to the ADVANCED disclosure only.
        updatedLabel.text = "Diagnostics refresh failed — showing last known values"
        readinessPill.text = "Check failed"
        applyTone(readinessPill, StatusLevel.UNKNOWN.toneStyleClass)
        readinessHeadline.text = "Could not complete the diagnostics check — see Advanced details"
        readinessPill.notifyAccessibleAttributeChanged(AccessibleAttribute.TEXT)
        readinessHeadline.notifyAccessibleAttributeChanged(AccessibleAttribute.TEXT)
        advanced.renderFailure(error)
    }

    private fun renderReadiness(report: ReadinessReport) {
        readinessPill.text = report.pillText
        applyTone(readinessPill, report.overallLevel.toneStyleClass)
        readinessHeadline.text = report.headline
        // This band refreshes on an unattended 10s timer (see startAutoRefresh) as well as on
        // manual Refresh/Retry — a screen reader would otherwise never notice the readiness
        // state changed underneath it.
        readinessPill.notifyAccessibleAttributeChanged(AccessibleAttribute.TEXT)
        readinessHeadline.notifyAccessibleAttributeChanged(AccessibleAttribute.TEXT)

        attentionContainer.children.clear()
        if (report.attentionAreas.isEmpty() && report.protectedAreas.isEmpty()) {
            attentionContainer.children += Label("No degraded areas. Everything the desktop depends on is reachable.")
                .apply { styleClass += "diagnostics-readiness-ok"; isWrapText = true }
        }
        report.attentionAreas.forEach { attentionContainer.children += areaRow(it) }
        report.protectedAreas.forEach { attentionContainer.children += areaRow(it) }
    }

    private fun areaRow(area: ReadinessArea): VBox {
        val titleRow = HBox(12.0).apply {
            alignment = Pos.CENTER_LEFT
            children += Label(area.name).apply {
                styleClass += "diagnostics-readiness-area-name"
                isWrapText = true
            }
            children += grow()
            children += Label(area.level.label).apply {
                styleClass.addAll("shell-status-pill", "diagnostics-status-pill", area.level.toneStyleClass)
            }
        }
        return VBox(4.0).apply {
            styleClass += "diagnostics-readiness-area"
            children += titleRow
            children += Label(area.summary).apply {
                styleClass += "diagnostics-readiness-area-summary"
                isWrapText = true
            }
            children += Label("Action: ${area.recommendedAction}").apply {
                styleClass += "diagnostics-readiness-area-action"
                isWrapText = true
            }
        }
    }

    private fun grow(): Region {
        val spacer = Region()
        HBox.setHgrow(spacer, Priority.ALWAYS)
        return spacer
    }

    private fun applyTone(label: Label, toneClass: String) {
        label.styleClass.removeIf {
            it == "shell-status-pill" || it == "diagnostics-status-pill" || it.startsWith("shell-status-tone-")
        }
        label.styleClass.addAll("shell-status-pill", "diagnostics-status-pill", toneClass)
    }

    private fun loadStylesheet() {
        javaClass.getResource("/css/diagnostics-readiness.css")?.toExternalForm()?.let { stylesheets += it }
    }
}
