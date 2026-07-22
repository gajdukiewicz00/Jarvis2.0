package org.jarvis.desktop.ui.tabs

import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.fasterxml.jackson.module.kotlin.readValue
import javafx.application.Platform
import javafx.scene.control.Button
import javafx.scene.control.ButtonBar
import javafx.scene.control.ButtonType
import javafx.scene.control.Dialog
import javafx.scene.control.Label
import javafx.scene.control.Tab
import javafx.scene.layout.FlowPane
import javafx.scene.layout.VBox
import org.jarvis.desktop.api.ApiClient
import org.jarvis.desktop.features.smarthome.SmartHomeActionReadModel
import org.jarvis.desktop.model.SmartHomeActionCommand
import org.jarvis.desktop.model.SmartHomeDeviceDto
import org.jarvis.desktop.service.SmartHomeStateFormatter
import org.slf4j.LoggerFactory

/**
 * Smart Home device list.
 *
 * HONEST STATUS: the shipped smart-home backend serves a hardcoded seed catalog
 * dispatched through either a `mock` transport (local-only simulation) or an
 * unacknowledged `mqtt` fire-and-forget transport (the default). Neither
 * confirms that a physical device is actually present, so a device is only ever
 * shown as **Connected** (success/green) when the backend state explicitly
 * reports it live (`online`/`reachable`/`connected` == true) through a real
 * provider. Mock, unconfigured and offline devices render with muted/warning
 * tones instead, so the UI never claims a simulated device is a real, ready one.
 *
 * Visuals use the shared shell design-system classes (see css/shell.css); this
 * class carries no inline `-fx-*` styles or hex colours, and no emoji glyphs.
 */
class DevicesTab(private val apiClient: ApiClient) {
    companion object {
        private const val UNASSIGNED_ROOM = "Unassigned"
        private const val STATUS_PILL = "shell-status-pill"

        // Provider names that mean "this is a simulated / demo device", never a real one.
        private val SIMULATED_PROVIDERS =
            setOf("mock", "demo", "simulated", "simulator", "sample", "seed", "fake", "stub", "test")

        // Provider names (or blanks) that mean "no real provider is wired up yet".
        private val NOT_CONFIGURED_PROVIDERS = setOf("unknown", "none", "unconfigured", "n/a", "null")

        // Reachability flags the backend may set in a device's state map. These are
        // connectivity signals, NOT functional state like `power` or `locked`.
        private val CONNECTIVITY_KEYS = listOf("online", "reachable", "connected", "available")

        // Actions that physically (un)secure a space and must be confirmed by the owner.
        private val SENSITIVE_ACTIONS = setOf("LOCK", "UNLOCK")
    }

    /** Semantic status tones, mapped to the shared shell status-pill tone classes. */
    private enum class StatusTone(val styleClass: String) {
        MUTED("shell-status-tone-muted"),
        INFO("shell-status-tone-info"),
        SUCCESS("shell-status-tone-success"),
        WARNING("shell-status-tone-warning"),
        ERROR("shell-status-tone-error")
    }

    private data class DeviceStatus(val label: String, val tone: StatusTone)

    private val logger = LoggerFactory.getLogger(DevicesTab::class.java)
    val tab = Tab("Devices")
    private val statusLabel = Label().apply { styleClass += STATUS_PILL }
    private val objectMapper = jacksonObjectMapper()
    private val actionModel = SmartHomeActionReadModel(apiClient)
    private val deviceContainer = VBox(12.0)

    init {
        val content = VBox(16.0)
        content.children.add(Label("Smart Home Devices").apply { styleClass += "shell-page-title" })
        content.children.add(
            Label(
                "Devices are served from a built-in seed catalog. A device is marked Connected " +
                    "only when a real provider reports it live."
            ).apply {
                styleClass += "shell-page-subtitle"
                isWrapText = true
            }
        )
        content.children.add(statusLabel)
        content.children.add(
            Button("Refresh devices").apply {
                styleClass += "shell-action-button"
                setOnAction { loadDevices() }
            }
        )
        content.children.add(deviceContainer)

        // The Smart Home route (SmartHomeView) is itself a ScrollPane that unwraps
        // this content, so the list already lives inside the shell's page scroll —
        // we must NOT add a second ScrollPane here (no fixed heights, nothing clips).
        tab.content = content
        tab.isClosable = false

        loadDevices()
    }

    fun refresh() {
        loadDevices()
    }

    private fun loadDevices() {
        applyStatus("Loading smart-home devices...", StatusTone.INFO)

        Thread {
            try {
                val devices: List<SmartHomeDeviceDto> = objectMapper.readValue(apiClient.get("/smarthome/devices"))
                Platform.runLater {
                    renderDevices(devices)
                    applyStatus("Loaded ${devices.size} device(s)", StatusTone.INFO)
                }
            } catch (e: Exception) {
                logger.error("Failed to load smart-home devices: {}", e.message, e)
                Platform.runLater {
                    deviceContainer.children.setAll(
                        Label("Unable to load devices.").apply { styleClass += "shell-section-subtitle" }
                    )
                    applyStatus(e.message ?: "Failed to load devices", StatusTone.ERROR)
                }
            }
        }.apply {
            isDaemon = true
            name = "jarvis-desktop-devices-load"
            start()
        }
    }

    private fun renderDevices(devices: List<SmartHomeDeviceDto>) {
        deviceContainer.children.clear()
        if (devices.isEmpty()) {
            deviceContainer.children.add(emptyState())
            return
        }

        // When nothing on the page is backed by a real, live provider, say so plainly.
        if (devices.all { classify(it).tone == StatusTone.MUTED }) {
            deviceContainer.children.add(providerNotConfiguredBanner())
        }

        val devicesByRoom = devices.groupBy { it.room.ifBlank { UNASSIGNED_ROOM } }
        val roomOrder = devicesByRoom.keys.sortedWith(
            compareBy({ it == UNASSIGNED_ROOM }, { it.lowercase() })
        )

        roomOrder.forEach { room ->
            deviceContainer.children.add(Label(room).apply { styleClass += "shell-section-title" })
            devicesByRoom.getValue(room).forEach { device ->
                deviceContainer.children.add(deviceCard(device))
            }
        }
    }

    private fun emptyState(): VBox = VBox(6.0).apply {
        styleClass += "shell-section-card"
        children.add(Label("No devices discovered").apply { styleClass += "shell-section-title" })
        children.add(
            Label("The gateway returned no smart-home devices. Connect a provider or add a device, then refresh.").apply {
                styleClass += "shell-section-subtitle"
                isWrapText = true
            }
        )
    }

    private fun providerNotConfiguredBanner(): VBox = VBox(6.0).apply {
        styleClass += "shell-section-card"
        children.add(Label("No real smart-home provider connected").apply { styleClass += "shell-section-title" })
        children.add(
            Label(
                "Every device below is part of the built-in simulated catalog. Actions update local " +
                    "state only and are not sent to physical hardware."
            ).apply {
                styleClass += "shell-section-subtitle"
                isWrapText = true
            }
        )
    }

    private fun deviceCard(device: SmartHomeDeviceDto): VBox = VBox(6.0).apply {
        styleClass += "shell-section-card"
        children.add(Label("${device.displayName} • ${device.room}").apply { styleClass += "shell-section-title" })
        children.add(statusPill(classify(device)))
        children.add(
            Label("State: ${SmartHomeStateFormatter.summarize(device)}").apply { styleClass += "shell-section-subtitle" }
        )
        children.add(
            Label("Provider: ${device.provider.ifBlank { "not configured" }}").apply {
                styleClass += "shell-section-subtitle"
            }
        )
        children.add(actionButtons(device))
    }

    private fun statusPill(status: DeviceStatus): Label = Label(status.label).apply {
        styleClass += STATUS_PILL
        styleClass += status.tone.styleClass
    }

    /**
     * Classify a device HONESTLY for display. Success (green) is reserved for a
     * real provider that reports the device live; mock, unconfigured and offline
     * devices get muted/warning tones so a simulated device is never shown ready.
     */
    private fun classify(device: SmartHomeDeviceDto): DeviceStatus {
        val provider = device.provider.trim()
        val providerKey = provider.lowercase()

        if (isOffline(device.state)) {
            return DeviceStatus("Offline • unreachable", StatusTone.WARNING)
        }
        if (provider.isBlank() || providerKey in NOT_CONFIGURED_PROVIDERS) {
            return DeviceStatus("Provider not configured", StatusTone.MUTED)
        }
        if (providerKey in SIMULATED_PROVIDERS) {
            return DeviceStatus("Simulated • mock provider", StatusTone.MUTED)
        }
        if (isOnline(device.state)) {
            return DeviceStatus("Connected • $provider", StatusTone.SUCCESS)
        }
        return DeviceStatus("Configured • $provider (not confirmed live)", StatusTone.INFO)
    }

    private fun isOffline(state: Map<String, Any?>): Boolean =
        CONNECTIVITY_KEYS.any { state[it] == false }

    private fun isOnline(state: Map<String, Any?>): Boolean =
        CONNECTIVITY_KEYS.any { state[it] == true }

    private fun actionButtons(device: SmartHomeDeviceDto): FlowPane {
        val row = FlowPane(8.0, 8.0)
        val actions = device.supportedActions.toSet()

        fun addButton(label: String, action: String, payload: String? = null) {
            if (actions.contains(action)) {
                row.children.add(
                    Button(label).apply {
                        styleClass += if (action in SENSITIVE_ACTIONS) "shell-action-button-danger" else "shell-action-button"
                        setOnAction { executeAction(device, SmartHomeActionCommand(action, payload)) }
                    }
                )
            }
        }

        addButton("Toggle", "TOGGLE")
        addButton("On", "TURN_ON")
        addButton("Off", "TURN_OFF")
        addButton("Dim", "DIM")
        addButton("Brighten", "BRIGHTEN")
        addButton("Warm", "SET_COLOR", "warm_white")
        addButton("Cool", "SET_COLOR", "cool_white")
        addButton("20°C", "SET_TEMPERATURE", "20")
        addButton("22°C", "SET_TEMPERATURE", "22")
        addButton("24°C", "SET_TEMPERATURE", "24")
        addButton("Lock", "LOCK")
        addButton("Unlock", "UNLOCK")

        return row
    }

    private fun executeAction(device: SmartHomeDeviceDto, command: SmartHomeActionCommand, confirm: Boolean = false) {
        applyStatus("Sending ${command.action} to ${device.displayName}...", StatusTone.INFO)

        Thread {
            try {
                val outcome = actionModel.execute(device.id, command.action, command.payload, confirm)
                Platform.runLater {
                    when {
                        outcome.success -> {
                            applyStatus("${device.displayName}: ${command.action} sent", StatusTone.SUCCESS)
                            loadDevices()
                        }
                        outcome.needsConfirmation && !confirm -> {
                            applyStatus("${device.displayName}: ${command.action} needs confirmation", StatusTone.WARNING)
                            if (confirmSecurityCriticalAction(device.displayName, command.action)) {
                                executeAction(device, command, confirm = true)
                            }
                        }
                        else -> {
                            applyStatus("${device.displayName}: ${outcome.message ?: "Action failed"}", StatusTone.ERROR)
                        }
                    }
                }
            } catch (e: Exception) {
                logger.error("Failed to execute smart-home action {} for {}: {}", command.action, device.id, e.message, e)
                Platform.runLater {
                    applyStatus("${device.displayName}: ${e.message ?: "Action failed"}", StatusTone.ERROR)
                }
            }
        }.apply {
            isDaemon = true
            name = "jarvis-desktop-devices-action"
            start()
        }
    }

    /** Swap the status pill's text and tone, keeping the shared pill shape class. */
    private fun applyStatus(text: String, tone: StatusTone) {
        statusLabel.text = text
        statusLabel.styleClass.removeAll(StatusTone.values().map { it.styleClass })
        if (!statusLabel.styleClass.contains(STATUS_PILL)) {
            statusLabel.styleClass.add(STATUS_PILL)
        }
        statusLabel.styleClass.add(tone.styleClass)
    }

    /** Security-critical devices (locks/doors/garages) require an explicit owner confirmation. */
    private fun confirmSecurityCriticalAction(deviceLabel: String, action: String): Boolean {
        val dialog = Dialog<ButtonType>()
        dialog.title = "Confirm action"
        dialog.headerText = "Confirm $action on $deviceLabel"
        dialog.dialogPane.content = Label(
            "This is a security-critical device (lock/door/garage). Confirm to proceed."
        ).apply { isWrapText = true }
        val confirmButton = ButtonType("Confirm", ButtonBar.ButtonData.OK_DONE)
        dialog.dialogPane.buttonTypes.setAll(confirmButton, ButtonType.CANCEL)
        return dialog.showAndWait().orElse(ButtonType.CANCEL) == confirmButton
    }
}
