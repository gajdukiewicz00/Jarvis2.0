package org.jarvis.desktop.shell

import javafx.application.Platform
import javafx.geometry.Insets
import javafx.geometry.Pos
import javafx.scene.AccessibleAttribute
import javafx.scene.control.Label
import javafx.scene.control.TextField
import javafx.scene.control.ToggleButton
import javafx.scene.control.Tooltip
import javafx.scene.input.KeyCode
import javafx.scene.layout.HBox
import javafx.scene.layout.Priority
import javafx.scene.layout.Region
import javafx.scene.layout.VBox
import org.jarvis.agent.status.StatusAggregator
import org.jarvis.desktop.api.ApiClient
import org.jarvis.desktop.auth.TokenManager
import org.jarvis.desktop.config.ResolvedDesktopConfig
import org.jarvis.desktop.features.panic.PanicControlService
import org.jarvis.desktop.features.status.ServiceStatusReadModel
import org.jarvis.desktop.features.status.StatusLevel
import org.jarvis.desktop.features.status.toStatusLevel
import org.jarvis.desktop.runtime.DesktopRuntimeMonitor
import org.jarvis.desktop.runtime.toStatusLevel
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

class ShellTopBar(
    private val navigator: ShellNavigator,
    private val panicControlService: PanicControlService = PanicControlService(ApiClient()),
    private val onOpenCommandPalette: () -> Unit = {},
    private val onOpenServiceStatus: () -> Unit = {}
) : HBox(18.0) {
    private val routeTitle = Label()
    private val backendStatusPill = Label("Checking backend")
    private val servicesStatusPill = Label("Services: checking").apply {
        styleClass.addAll("shell-status-pill", "shell-services-pill", "shell-status-tone-muted")
    }
    private val endpointLabel = Label()
    private val notificationsLabel = Label("Alerts: 0")
    private val profileLabel = Label()
    private val panicButton = ToggleButton("Panic").apply {
        styleClass.addAll("shell-panic-button", "shell-action-button-danger")
        tooltip = Tooltip(
            "Engage the global panic kill-switch — halts every automated action path"
        )
    }

    private val panicWorker = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "jarvis-desktop-app-topbar-panic").apply { isDaemon = true }
    }
    private val panicInFlight = AtomicBoolean(false)

    private val routeListener: (ShellRoute) -> Unit = { route ->
        routeTitle.text = route.title
    }

    init {
        styleClass += "shell-top-bar"
        alignment = Pos.CENTER_LEFT
        padding = Insets(18.0, 24.0, 18.0, 24.0)

        val titleBlock = VBox(2.0).apply {
            alignment = Pos.CENTER_LEFT
            children += Label("Jarvis").apply {
                styleClass += "shell-app-title"
            }
            children += routeTitle.apply {
                styleClass += "shell-route-title"
            }
        }

        val commandField = TextField().apply {
            promptText = "Search or type a command  (Ctrl+K)"
            isFocusTraversable = false
            styleClass += "shell-command-field"
            maxWidth = 420.0
            setOnMouseClicked { onOpenCommandPalette() }
        }

        val spacer = Region()
        HBox.setHgrow(spacer, Priority.ALWAYS)

        val statusRow = HBox(10.0).apply {
            alignment = Pos.CENTER_RIGHT
            children += backendStatusPill.apply { styleClass += "shell-status-pill" }
            children += servicesStatusPill.apply {
                setOnMouseClicked { onOpenServiceStatus() }
                // The pill LOOKS clickable (hand cursor) but a plain Label is not
                // focus-traversable and has no keyboard activation by default — that
                // fails WCAG 2.1.1 Keyboard even though Service Status is also reachable
                // from the sidebar/command palette. Make the mouse and keyboard paths
                // equivalent: Tab reaches it, Enter/Space opens the same screen.
                isFocusTraversable = true
                accessibleText = "Service status"
                setOnKeyPressed { event ->
                    if (event.code == KeyCode.ENTER || event.code == KeyCode.SPACE) {
                        onOpenServiceStatus()
                        event.consume()
                    }
                }
            }
            children += panicButton
            children += endpointLabel.apply { styleClass += "shell-top-meta" }
            children += notificationsLabel.apply { styleClass += "shell-top-meta" }
            children += profileLabel.apply { styleClass += "shell-profile-chip" }
        }

        children.addAll(titleBlock, commandField, spacer, statusRow)
        navigator.addListener(routeListener)

        panicButton.setOnAction { togglePanic() }
    }

    fun dispose() {
        navigator.removeListener(routeListener)
        panicWorker.shutdownNow()
    }

    fun renderConfig(config: ResolvedDesktopConfig) {
        endpointLabel.text = config.apiGatewayBaseUrl
        profileLabel.text = TokenManager.getUsername() ?: "Offline user"
    }

    fun renderRuntime(snapshot: DesktopRuntimeMonitor.Snapshot) {
        backendStatusPill.text = when (snapshot.backend.state) {
            DesktopRuntimeMonitor.ConnectionState.CONNECTED -> "Backend healthy"
            DesktopRuntimeMonitor.ConnectionState.CONNECTING -> "Backend connecting"
            DesktopRuntimeMonitor.ConnectionState.DEGRADED -> "Backend degraded"
            DesktopRuntimeMonitor.ConnectionState.DISCONNECTED -> "Backend offline"
            DesktopRuntimeMonitor.ConnectionState.ERROR -> "Backend error"
            DesktopRuntimeMonitor.ConnectionState.UNKNOWN -> "Backend unknown"
        }

        backendStatusPill.styleClass.removeIf { it.startsWith("shell-status-tone-") }
        // Tone comes from the shared StatusLevel vocabulary so the backend pill can never
        // disagree with Service Status / Diagnostics about what counts as healthy.
        backendStatusPill.styleClass += snapshot.backend.state.toStatusLevel().toneStyleClass
        notificationsLabel.text = "Alerts: ${snapshot.events.count { it.severity == DesktopRuntimeMonitor.EventSeverity.ERROR }}"
        // This pill updates on an unattended poll (no user action triggers it), so a screen
        // reader needs an explicit nudge to notice the text actually changed.
        backendStatusPill.notifyAccessibleAttributeChanged(AccessibleAttribute.TEXT)
        notificationsLabel.notifyAccessibleAttributeChanged(AccessibleAttribute.TEXT)
    }

    /** Pushed periodically by the shell owner — this Node never polls network itself. */
    fun renderServiceStatus(snapshot: ServiceStatusReadModel.Snapshot) {
        val healthy = snapshot.healthyCount
        val total = snapshot.services.size
        servicesStatusPill.text = "Services: $healthy/$total up"
        servicesStatusPill.styleClass.removeIf { it.startsWith("shell-status-tone-") }
        val downServices = snapshot.downServices
        val down = downServices.count { it.status.toStatusLevel() == StatusLevel.DOWN }
        val degraded = downServices.count { it.status.toStatusLevel() == StatusLevel.DEGRADED }
        // HONESTY: a service that only answered 401/403 (PROTECTED) is reachable but NOT
        // functionally verified — the top-bar pill must not go fully green ("up") on the strength
        // of auth-gated probes. Only all-UP earns the success tone; any PROTECTED → info.
        val protected = snapshot.services.count { it.status.toStatusLevel() == StatusLevel.PROTECTED }
        servicesStatusPill.styleClass += when {
            down > 0 -> StatusLevel.DOWN.toneStyleClass
            degraded > 0 -> StatusLevel.DEGRADED.toneStyleClass
            protected > 0 -> StatusLevel.PROTECTED.toneStyleClass
            total > 0 -> StatusLevel.UP.toneStyleClass
            else -> StatusLevel.UNKNOWN.toneStyleClass
        }
        servicesStatusPill.tooltip = if (downServices.isEmpty()) {
            Tooltip("All $total service(s) reachable. Click to open Service Status.")
        } else {
            Tooltip(
                "Down/degraded:\n" +
                    downServices.joinToString("\n") { svc ->
                        "- ${svc.name} (${svc.status.name})" + (svc.detail?.let { ": $it" } ?: "")
                    } +
                    "\nClick to open Service Status."
            )
        }
        // Keep the programmatic name in step with the visible text (activation is Enter/Space
        // or click; both open Service Status) and tell AT the auto-refreshed text changed.
        servicesStatusPill.accessibleText = "${servicesStatusPill.text}. Activate to open Service Status."
        servicesStatusPill.notifyAccessibleAttributeChanged(AccessibleAttribute.TEXT)
    }

    private fun togglePanic() {
        if (!panicInFlight.compareAndSet(false, true)) {
            // Revert the click — a request is already in flight.
            panicButton.isSelected = !panicButton.isSelected
            return
        }

        val engaging = panicButton.isSelected
        panicButton.isDisable = true

        panicWorker.execute {
            try {
                val snapshot = if (engaging) panicControlService.engage() else panicControlService.clear()
                Platform.runLater { renderPanic(snapshot) }
            } catch (e: Exception) {
                Platform.runLater {
                    panicButton.isSelected = !engaging
                    notificationsLabel.text = "Panic action failed: ${e.message ?: "unknown error"}"
                }
            } finally {
                panicInFlight.set(false)
                Platform.runLater { panicButton.isDisable = false }
            }
        }
    }

    private fun renderPanic(snapshot: PanicControlService.PanicSnapshot) {
        panicButton.isSelected = snapshot.engaged
        panicButton.text = if (snapshot.engaged) "Panic engaged" else "Panic"
        panicButton.tooltip = Tooltip(snapshot.detail)
    }
}
