package org.jarvis.desktop.features.settings

import javafx.application.Platform
import javafx.geometry.Insets
import javafx.geometry.Pos
import javafx.scene.Node
import javafx.scene.control.Button
import javafx.scene.control.CheckBox
import javafx.scene.control.ComboBox
import javafx.scene.control.Label
import javafx.scene.control.ProgressIndicator
import javafx.scene.control.ScrollPane
import javafx.scene.control.TextField
import javafx.scene.control.TitledPane
import javafx.scene.input.KeyCode
import javafx.scene.input.KeyEvent
import javafx.scene.layout.FlowPane
import javafx.scene.layout.GridPane
import javafx.scene.layout.HBox
import javafx.scene.layout.Priority
import javafx.scene.layout.Region
import javafx.scene.layout.VBox
import org.jarvis.desktop.api.ApiClient
import org.jarvis.desktop.auth.TokenManager
import org.jarvis.desktop.components.ScrollableFormPage
import org.jarvis.desktop.components.StickyActionFooter
import org.jarvis.desktop.config.AppConfig
import org.jarvis.desktop.config.ResolvedDesktopConfig
import org.jarvis.desktop.i18n.I18n
import org.jarvis.desktop.service.DesktopServiceHealthChecker
import org.jarvis.desktop.shell.ShellRouteContent
import org.jarvis.desktop.theme.ThemePreference
import java.net.URI
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Settings screen with a stable three-region layout ([ScrollableFormPage]):
 * a FIXED page header, a SCROLLABLE body, and a sticky [StickyActionFooter].
 *
 * The view itself stays a [ScrollPane] (so the shell mounts it as-is instead of
 * wrapping it in an outer scroller) but delegates ALL vertical scrolling to the
 * body region of the form page. `isFitToHeight = true` stretches the inner
 * BorderPane to the viewport, so the footer's Save/Revert actions and its
 * unsaved-changes / restart-required indicators are always reachable — even
 * when the effective window is small at 200% display scaling.
 *
 * Provider probing (config resolution + service checks) runs off the FX thread
 * on [worker], matching AnalyticsView/DiagnosticsView, so a slow/unreachable
 * runtime never freezes the UI.
 */
class SettingsView(
    apiClient: ApiClient,
    private val onLogout: () -> Unit
) : ScrollPane(), ShellRouteContent {
    private val serviceChecker = DesktopServiceHealthChecker(apiClient = apiClient)
    private val worker = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "jarvis-desktop-app-settings").apply { isDaemon = true }
    }
    private val checkInFlight = AtomicBoolean(false)
    private val configLoadInFlight = AtomicBoolean(false)
    private val timeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss").withZone(ZoneId.systemDefault())

    private val languageOptions = I18n.supportedLocales.map(::LocaleOption)

    private val subtitleLabel = Label()
    private val feedbackPill = statusPill("Settings")
    private val feedbackLabel = Label(
        "Desktop settings follow active runtime endpoints unless a manual override is pinned."
    ).apply {
        styleClass += "settings-feedback-text"
        isWrapText = true
    }

    private val recheckButton = Button("Re-check services")
    private val logoutButton = Button("Logout")

    private val footer = StickyActionFooter(primaryText = "Save changes", secondaryText = "Revert")

    private val manualOverrideCheckBox = CheckBox("Pin API Gateway URL manually")
    private val gatewayUrlField = TextField()
    private val languageCombo = ComboBox<LocaleOption>()
    private val starkLabThemeCheckBox = CheckBox("Enable \"Stark Lab\" accent theme")

    private val endpointLoadSpinner = ProgressIndicator().apply {
        prefWidth = 18.0
        prefHeight = 18.0
        isVisible = false
        isManaged = false
    }

    private val selectionModeLabel = valueLabel()
    private val sourceLabel = codeValueLabel()
    private val reasonLabel = valueLabel("settings-decision-value")
    private val gatewayBaseLabel = codeValueLabel()
    private val apiBaseLabel = codeValueLabel()
    private val voiceWsLabel = codeValueLabel()
    private val pcControlWsLabel = codeValueLabel()
    private val effectiveLocaleLabel = valueLabel()
    private val voiceLanguageLabel = codeValueLabel()
    private val themeLabel = valueLabel()

    private val serviceSummaryPill = statusPill("Checks idle")
    private val serviceMetaLabel = Label("Service checks have not run in this shell session yet.").apply {
        styleClass += "settings-meta-label"
        isWrapText = true
    }
    private val serviceChecksContainer = VBox(10.0).apply {
        styleClass += "settings-check-list"
    }

    private val authStatusLabel = valueLabel()
    private val usernameLabel = valueLabel()
    private val roleLabel = valueLabel()
    private val userIdLabel = codeValueLabel()
    private val tokenStateLabel = valueLabel()

    private val buildVersionLabel = valueLabel()
    private val buildStackLabel = valueLabel()
    private val buildThemeLabel = valueLabel()
    private val buildRuntimeLabel = valueLabel()

    /** Collapsed by default: technical endpoint-override controls live here. */
    private lateinit var advancedEndpointPane: TitledPane
    private lateinit var formPage: ScrollableFormPage

    /** Last-saved configuration; the baseline dirty-tracking compares against. */
    private var baseline: ResolvedDesktopConfig? = null

    /** Suppress dirty recomputation while programmatically rendering config into controls. */
    private var suppressDirty = false

    private val configListener: (ResolvedDesktopConfig) -> Unit = { config ->
        Platform.runLater { renderConfig(config) }
    }

    init {
        styleClass += "shell-route-scroll"
        isFitToWidth = true
        isFitToHeight = true
        hbarPolicy = ScrollPane.ScrollBarPolicy.NEVER
        vbarPolicy = ScrollPane.ScrollBarPolicy.NEVER
        content = buildFormPage()

        languageCombo.items.addAll(languageOptions)
        manualOverrideCheckBox.setOnAction {
            gatewayUrlField.isDisable = !manualOverrideCheckBox.isSelected
        }
        starkLabThemeCheckBox.setOnAction { ThemePreference.setEnabled(starkLabThemeCheckBox.isSelected) }

        footer.onPrimary { saveSettings() }
        footer.onSecondary { revertSettings() }
        recheckButton.setOnAction { checkServices() }
        logoutButton.setOnAction { logout() }

        wireDirtyTracking()
        installEscapeGuard()

        AppConfig.addListener(configListener)
    }

    override fun onRouteActivated() {
        renderSessionDetails()
        renderBuildInfo()
        starkLabThemeCheckBox.isSelected = ThemePreference.isEnabled()
        loadConfigInBackground()
        if (serviceChecksContainer.children.isEmpty()) {
            checkServices()
        }
    }

    override fun onShellShutdown() {
        AppConfig.removeListener(configListener)
        worker.shutdownNow()
    }

    // ---- layout ----------------------------------------------------------

    private fun buildFormPage(): Node {
        formPage = ScrollableFormPage(
            header = buildHeader(),
            body = buildBody(),
            footer = footer
        )
        return formPage
    }

    private fun buildHeader(): Node {
        return VBox(8.0).apply {
            styleClass += "settings-header-actions"
            padding = Insets(24.0, 24.0, 12.0, 24.0)
            children += Label("Settings").apply { styleClass += "shell-page-title" }
            children += subtitleLabel.apply {
                styleClass += "shell-page-subtitle"
                isWrapText = true
            }
        }
    }

    private fun buildBody(): Region {
        val feedbackRow = HBox(12.0).apply {
            styleClass += "settings-feedback-row"
            alignment = Pos.CENTER_LEFT
            children += feedbackPill
            children += feedbackLabel
        }

        val topCards = FlowPane(16.0, 16.0).apply {
            styleClass += "settings-card-grid"
            children.addAll(
                environmentCard(),
                resolvedEndpointsCard(),
                generalSettingsCard()
            )
        }

        val bottomCards = FlowPane(16.0, 16.0).apply {
            styleClass += "settings-card-grid"
            children.addAll(
                accountCard(),
                aboutCard()
            )
        }

        return VBox(18.0).apply {
            styleClass += "shell-settings-view"
            padding = Insets(4.0, 24.0, 24.0, 24.0)
            children.addAll(feedbackRow, topCards, servicesCard(), bottomCards)
        }
    }

    private fun environmentCard(): VBox {
        val visibleGrid = formGrid().apply {
            add(settingLabel("Endpoint mode"), 0, 0)
            add(selectionModeLabel, 1, 0)
        }

        val advancedGrid = formGrid().apply {
            add(settingLabel("Manual override"), 0, 0)
            add(manualOverrideCheckBox, 1, 0)
            add(settingLabel("Pinned gateway URL"), 0, 1)
            add(gatewayUrlField.apply { promptText = "http://127.0.0.1:8080" }, 1, 1)
            add(settingLabel("Active source"), 0, 2)
            add(sourceLabel, 1, 2)
            add(settingLabel("Endpoint decision"), 0, 3)
            add(reasonLabel, 1, 3)
        }

        advancedEndpointPane = TitledPane("Advanced: endpoint override", advancedGrid).apply {
            styleClass += "settings-advanced-pane"
            isExpanded = false
            isAnimated = false
        }

        return sectionCard(
            title = "Environment and endpoint policy",
            subtitle = "Control whether the desktop follows active local runtime endpoints or pins a manual gateway URL.",
            body = VBox(12.0).apply { children.addAll(visibleGrid, advancedEndpointPane) }
        )
    }

    private fun resolvedEndpointsCard(): VBox {
        val grid = formGrid().apply {
            add(settingLabel("Gateway base"), 0, 0)
            add(gatewayBaseLabel, 1, 0)
            add(settingLabel("API client"), 0, 1)
            add(apiBaseLabel, 1, 1)
            add(settingLabel("Voice WebSocket"), 0, 2)
            add(voiceWsLabel, 1, 2)
            add(settingLabel("PC Control WebSocket"), 0, 3)
            add(pcControlWsLabel, 1, 3)
            add(settingLabel("Voice language"), 0, 4)
            add(voiceLanguageLabel, 1, 4)
        }

        val card = sectionCard(
            title = "Resolved endpoints",
            subtitle = "Read-only summary of the exact URLs the unified shell will use right now.",
            body = grid
        )
        // Inline probe progress lives with the endpoints it is resolving. Building the
        // HBox re-parents the title label (auto-removing it from the card), so we then
        // splice the composed row back in at the top, leaving the subtitle intact.
        val titleLabel = card.children.first()
        val titleRow = HBox(10.0, titleLabel, endpointLoadSpinner).apply {
            alignment = Pos.CENTER_LEFT
        }
        card.children.add(0, titleRow)
        return card
    }

    private fun generalSettingsCard(): VBox {
        val grid = formGrid().apply {
            add(settingLabel("Locale"), 0, 0)
            add(languageCombo, 1, 0)
            add(settingLabel("Effective locale"), 0, 1)
            add(effectiveLocaleLabel, 1, 1)
            add(settingLabel("Theme"), 0, 2)
            add(themeLabel, 1, 2)
            add(settingLabel("Stark Lab accent"), 0, 3)
            add(starkLabThemeCheckBox, 1, 3)
        }

        return sectionCard(
            title = "General settings",
            subtitle = "Locale is configurable. The base unified shell theme stays dark; \"Stark Lab\" layers a " +
                "cinematic HUD accent skin on top and takes effect immediately.",
            body = grid
        )
    }

    private fun servicesCard(): VBox {
        val headerRow = HBox(12.0).apply {
            alignment = Pos.CENTER_LEFT
            children += VBox(4.0).apply {
                children += Label("Service checks").apply { styleClass += "shell-section-title" }
                children += Label(
                    "Observation-only checks for the currently resolved API and WebSocket endpoints."
                ).apply {
                    styleClass += "shell-section-subtitle"
                    isWrapText = true
                }
            }
            val spacer = Region()
            HBox.setHgrow(spacer, Priority.ALWAYS)
            children += spacer
            children += serviceSummaryPill
            children += recheckButton.apply { styleClass += "shell-action-button" }
        }

        return VBox(12.0).apply {
            styleClass += "shell-section-card"
            children.addAll(headerRow, serviceMetaLabel, serviceChecksContainer)
        }
    }

    private fun accountCard(): VBox {
        val grid = formGrid().apply {
            add(settingLabel("Session"), 0, 0)
            add(authStatusLabel, 1, 0)
            add(settingLabel("Username"), 0, 1)
            add(usernameLabel, 1, 1)
            add(settingLabel("Role"), 0, 2)
            add(roleLabel, 1, 2)
            add(settingLabel("User ID"), 0, 3)
            add(userIdLabel, 1, 3)
            add(settingLabel("Token state"), 0, 4)
            add(tokenStateLabel, 1, 4)
        }

        return sectionCard(
            title = "Account and session",
            subtitle = "Current identity resolved from the desktop token store.",
            body = VBox(16.0).apply {
                children += grid
                children += HBox(12.0).apply {
                    children += logoutButton.apply {
                        styleClass += "shell-action-button-danger"
                    }
                }
            }
        )
    }

    private fun aboutCard(): VBox {
        val grid = formGrid().apply {
            add(settingLabel("Product"), 0, 0)
            add(valueLabel("settings-plain-value").apply { text = "Jarvis Desktop Unified Shell" }, 1, 0)
            add(settingLabel("Version"), 0, 1)
            add(buildVersionLabel, 1, 1)
            add(settingLabel("Stack"), 0, 2)
            add(buildStackLabel, 1, 2)
            add(settingLabel("Theme"), 0, 3)
            add(buildThemeLabel, 1, 3)
            add(settingLabel("Runtime"), 0, 4)
            add(buildRuntimeLabel, 1, 4)
        }

        return sectionCard(
            title = "About and build info",
            subtitle = "Minimal build metadata for the new unified desktop application shell.",
            body = grid
        )
    }

    private fun sectionCard(title: String, subtitle: String, body: Node): VBox {
        return VBox(12.0).apply {
            styleClass += "shell-section-card"
            styleClass += "settings-section-card"
            prefWidth = 360.0
            minWidth = 320.0
            maxWidth = Double.MAX_VALUE
            children += Label(title).apply { styleClass += "shell-section-title" }
            children += Label(subtitle).apply {
                styleClass += "shell-section-subtitle"
                isWrapText = true
            }
            children += body
        }
    }

    private fun formGrid(): GridPane {
        return GridPane().apply {
            styleClass += "settings-form-grid"
            hgap = 16.0
            vgap = 12.0
        }
    }

    private fun settingLabel(text: String): Label {
        return Label(text).apply { styleClass += "settings-field-label" }
    }

    private fun valueLabel(extraStyle: String? = null): Label {
        return Label().apply {
            styleClass += "settings-plain-value"
            extraStyle?.let(styleClass::add)
            isWrapText = true
        }
    }

    private fun codeValueLabel(): Label {
        return Label().apply {
            styleClass.addAll("settings-plain-value", "settings-code-value")
            isWrapText = true
        }
    }

    // ---- dirty tracking + validation ------------------------------------

    private fun wireDirtyTracking() {
        val recompute: () -> Unit = { recomputeDirty() }
        manualOverrideCheckBox.selectedProperty().addListener { _, _, _ -> recompute() }
        gatewayUrlField.textProperty().addListener { _, _, _ -> recompute() }
        languageCombo.valueProperty().addListener { _, _, _ -> recompute() }
    }

    private fun recomputeDirty() {
        if (suppressDirty) return
        val current = baseline ?: return
        if (isDirtyAgainst(current)) footer.showUnsaved() else footer.showUnchanged()
    }

    private fun isDirtyAgainst(base: ResolvedDesktopConfig): Boolean {
        val localeChanged = (languageCombo.value?.locale?.toLanguageTag() ?: base.locale.toLanguageTag()) !=
            base.locale.toLanguageTag()
        val overrideChanged = manualOverrideCheckBox.isSelected != base.usesManualEndpointOverride
        val urlChanged = manualOverrideCheckBox.isSelected &&
            gatewayUrlField.text.trim() != base.apiGatewayBaseUrl
        return localeChanged || overrideChanged || urlChanged
    }

    /** The first control that fails client-side validation, or null when the form is valid. */
    private fun firstInvalidField(): Node? {
        if (manualOverrideCheckBox.isSelected && !isValidGatewayUrl(gatewayUrlField.text)) {
            return gatewayUrlField
        }
        return null
    }

    private fun isValidGatewayUrl(raw: String?): Boolean {
        val value = raw?.trim().orEmpty()
        if (value.isEmpty()) return false
        return runCatching {
            val uri = URI(value)
            (uri.scheme == "http" || uri.scheme == "https") && !uri.host.isNullOrBlank()
        }.getOrDefault(false)
    }

    // ---- actions ---------------------------------------------------------

    private fun saveSettings() {
        val invalid = firstInvalidField()
        if (invalid != null) {
            advancedEndpointPane.isExpanded = true
            footer.showValidationError("Enter a valid API gateway URL (http:// or https://).")
            showFeedback(
                headline = "Settings rejected",
                message = "The pinned gateway URL is not a valid http/https address.",
                toneClass = "shell-status-tone-error"
            )
            formPage.revealAndFocus(invalid)
            return
        }

        val locale = languageCombo.value?.locale ?: AppConfig.locale
        val manualOverride = manualOverrideCheckBox.isSelected
        val gatewayUrl = gatewayUrlField.text
        val preSaveBaseline = baseline

        footer.showSaving()

        worker.execute {
            val outcome = runCatching {
                AppConfig.saveSettings(
                    apiGatewayBaseUrl = gatewayUrl,
                    locale = locale,
                    manualEndpointOverride = manualOverride
                )
            }
            Platform.runLater {
                outcome
                    .onSuccess { resolved -> onSaveSucceeded(resolved, preSaveBaseline, locale) }
                    .onFailure { error -> onSaveFailed(error) }
            }
        }
    }

    private fun onSaveSucceeded(
        resolved: ResolvedDesktopConfig,
        preSaveBaseline: ResolvedDesktopConfig?,
        locale: Locale
    ) {
        I18n.setLocale(locale)
        renderConfig(resolved)
        footer.showSaved()

        val needsRestart = preSaveBaseline != null && (
            preSaveBaseline.locale.toLanguageTag() != resolved.locale.toLanguageTag() ||
                preSaveBaseline.apiGatewayBaseUrl != resolved.apiGatewayBaseUrl ||
                preSaveBaseline.usesManualEndpointOverride != resolved.usesManualEndpointOverride
            )
        if (needsRestart) {
            footer.setRestartRequired(true)
        }

        showFeedback(
            headline = if (resolved.usesManualEndpointOverride) "Manual override saved" else "Settings saved",
            message = if (resolved.usesManualEndpointOverride) {
                "Unified shell will keep using the pinned gateway URL until manual override is disabled."
            } else {
                "Unified shell will keep following active runtime endpoints automatically."
            },
            toneClass = "shell-status-tone-success"
        )
    }

    private fun onSaveFailed(error: Throwable) {
        val message = error.message ?: "Unexpected configuration error."
        footer.showBackendError(message)
        showFeedback(
            headline = if (error is IllegalStateException) "Settings rejected" else "Save failed",
            message = message,
            toneClass = "shell-status-tone-error"
        )
    }

    private fun revertSettings() {
        val base = baseline ?: return
        renderConfig(base)
        footer.showUnchanged()
        showFeedback(
            headline = "Changes reverted",
            message = "Editable fields were reset to the last saved configuration.",
            toneClass = "shell-status-tone-info"
        )
    }

    private fun loadConfigInBackground() {
        if (!configLoadInFlight.compareAndSet(false, true)) {
            return
        }
        endpointLoadSpinner.isVisible = true
        endpointLoadSpinner.isManaged = true

        worker.execute {
            val resolved = runCatching { AppConfig.reload() }
                .recoverCatching { AppConfig.current() }
                .getOrNull()
            Platform.runLater {
                endpointLoadSpinner.isVisible = false
                endpointLoadSpinner.isManaged = false
                configLoadInFlight.set(false)
                if (resolved != null) {
                    renderConfig(resolved)
                } else {
                    showFeedback(
                        headline = "Using last known config",
                        message = "Could not reload current endpoint resolution.",
                        toneClass = "shell-status-tone-warning"
                    )
                }
            }
        }
    }

    private fun checkServices() {
        if (!checkInFlight.compareAndSet(false, true)) {
            return
        }

        recheckButton.isDisable = true
        serviceMetaLabel.text = "Checking current API and WebSocket targets..."
        serviceSummaryPill.text = "Checking"
        applyTone(serviceSummaryPill, "shell-status-tone-info")

        worker.execute {
            try {
                val resolved = serviceChecker.resolvedConfig()
                val checks = serviceChecker.checkAll()
                Platform.runLater {
                    renderServiceChecks(resolved, checks, Instant.now())
                    showFeedback(
                        headline = "Service check complete",
                        message = "Desktop endpoint probes refreshed for ${resolved.apiGatewayBaseUrl}.",
                        toneClass = "shell-status-tone-success"
                    )
                }
            } catch (e: Exception) {
                Platform.runLater {
                    serviceMetaLabel.text = e.message ?: "Service checks failed."
                    serviceSummaryPill.text = "Checks failed"
                    applyTone(serviceSummaryPill, "shell-status-tone-error")
                    showFeedback(
                        headline = "Service check failed",
                        message = e.message ?: "Desktop endpoint probes could not be completed.",
                        toneClass = "shell-status-tone-error"
                    )
                }
            } finally {
                checkInFlight.set(false)
                Platform.runLater {
                    recheckButton.isDisable = false
                }
            }
        }
    }

    private fun logout() {
        logoutButton.isDisable = true
        showFeedback(
            headline = "Signing out",
            message = "Returning to the desktop login screen.",
            toneClass = "shell-status-tone-warning"
        )
        onLogout()
    }

    /** Escape must be non-destructive: it never discards unsaved edits. */
    private fun installEscapeGuard() {
        addEventFilter(KeyEvent.KEY_PRESSED) { event ->
            if (event.code == KeyCode.ESCAPE) {
                // Keep pending edits; simply consume so no ancestor treats it as cancel.
                event.consume()
            }
        }
    }

    // ---- rendering -------------------------------------------------------

    private fun renderConfig(config: ResolvedDesktopConfig) {
        suppressDirty = true
        try {
            subtitleLabel.text = buildString {
                append("Manage desktop endpoints, locale, service probes, and session details for the unified shell.")
                append(" Current API gateway: ")
                append(config.apiGatewayBaseUrl)
            }

            manualOverrideCheckBox.isSelected = config.usesManualEndpointOverride
            gatewayUrlField.isDisable = !config.usesManualEndpointOverride
            gatewayUrlField.text = config.apiGatewayBaseUrl
            languageCombo.selectionModel.select(languageOptions.firstOrNull { it.matches(config.locale) })

            selectionModeLabel.text = if (config.usesManualEndpointOverride) {
                "Manual override pinned"
            } else {
                "Automatic runtime detection"
            }
            sourceLabel.text = config.apiGatewaySource.description
            reasonLabel.text = config.apiGatewayReason

            gatewayBaseLabel.text = config.apiGatewayBaseUrl
            apiBaseLabel.text = config.apiBaseUrl
            voiceWsLabel.text = config.voiceWebSocketUrl
            pcControlWsLabel.text = config.pcControlWebSocketUrl
            effectiveLocaleLabel.text =
                "${config.locale.toLanguageTag()}  |  ${config.locale.getDisplayName(config.locale)}"
            voiceLanguageLabel.text = config.voiceLanguage
            themeLabel.text = "Dark-only unified shell"
        } finally {
            suppressDirty = false
        }

        baseline = config
        footer.showUnchanged()
    }

    private fun renderServiceChecks(
        resolved: ResolvedDesktopConfig,
        checks: List<DesktopServiceHealthChecker.ServiceCheck>,
        checkedAt: Instant
    ) {
        val online = checks.count { it.status == DesktopServiceHealthChecker.Status.ONLINE }
        val unauthorized = checks.count { it.status == DesktopServiceHealthChecker.Status.UNAUTHORIZED }
        val offline = checks.count { it.status == DesktopServiceHealthChecker.Status.OFFLINE }

        serviceSummaryPill.text = when {
            offline > 0 -> "Endpoints degraded"
            unauthorized > 0 -> "Auth required"
            checks.isNotEmpty() && online == checks.size -> "All reachable"
            else -> "Checks updated"
        }
        applyTone(serviceSummaryPill, toneForChecks(checks))
        serviceMetaLabel.text = listOf(
            "Updated ${timeFormatter.format(checkedAt)}",
            "Source ${resolved.apiGatewaySource.description}",
            "Online $online",
            "Unauthorized $unauthorized",
            "Offline $offline"
        ).joinToString("  |  ")

        serviceChecksContainer.children.clear()
        checks.forEach { check ->
            serviceChecksContainer.children += VBox(8.0).apply {
                styleClass += "settings-check-row"
                children += HBox(12.0).apply {
                    alignment = Pos.CENTER_LEFT
                    children += Label(check.name).apply { styleClass += "settings-check-title" }
                    val spacer = Region()
                    HBox.setHgrow(spacer, Priority.ALWAYS)
                    children += spacer
                    children += statusPill(check.status.name).apply {
                        applyTone(this, toneFor(check.status))
                    }
                }
                children += Label(check.target).apply {
                    styleClass += "settings-check-target"
                    isWrapText = true
                }
                children += Label(check.detail.ifBlank { "No extra detail." }).apply {
                    styleClass += "settings-check-detail"
                    isWrapText = true
                }
            }
        }
    }

    private fun renderSessionDetails() {
        val authenticated = TokenManager.isAuthenticated()
        authStatusLabel.text = if (authenticated) "Authenticated" else "Not authenticated"
        usernameLabel.text = TokenManager.getUsername() ?: "Offline user"
        roleLabel.text = TokenManager.getUserRole() ?: "Unknown"
        userIdLabel.text = TokenManager.getUserId() ?: "Unavailable"
        tokenStateLabel.text = if (TokenManager.getAccessToken().isNullOrBlank()) {
            "No access token stored"
        } else {
            "Access token available"
        }
    }

    private fun renderBuildInfo() {
        buildVersionLabel.text = SettingsView::class.java.`package`?.implementationVersion ?: "1.0.0"
        buildStackLabel.text = "Kotlin 1.9.20  |  JavaFX 21"
        buildThemeLabel.text = "Dark-only unified shell"
        buildRuntimeLabel.text = "${System.getProperty("java.version")}  |  ${System.getProperty("os.name")}"
    }

    private fun showFeedback(headline: String, message: String, toneClass: String) {
        feedbackPill.text = headline
        applyTone(feedbackPill, toneClass)
        feedbackLabel.text = message
    }

    private fun statusPill(text: String): Label {
        return Label(text).apply {
            styleClass.addAll("shell-status-pill", "shell-status-tone-muted")
        }
    }

    private fun applyTone(label: Label, toneClass: String) {
        label.styleClass.removeIf {
            it == "shell-status-pill" || it.startsWith("shell-status-tone-")
        }
        label.styleClass.addAll("shell-status-pill", toneClass)
    }

    private fun toneFor(status: DesktopServiceHealthChecker.Status): String {
        return when (status) {
            DesktopServiceHealthChecker.Status.ONLINE -> "shell-status-tone-success"
            DesktopServiceHealthChecker.Status.UNAUTHORIZED -> "shell-status-tone-warning"
            DesktopServiceHealthChecker.Status.OFFLINE -> "shell-status-tone-error"
        }
    }

    private fun toneForChecks(checks: List<DesktopServiceHealthChecker.ServiceCheck>): String {
        return when {
            checks.any { it.status == DesktopServiceHealthChecker.Status.OFFLINE } -> "shell-status-tone-error"
            checks.any { it.status == DesktopServiceHealthChecker.Status.UNAUTHORIZED } -> "shell-status-tone-warning"
            checks.isNotEmpty() && checks.all { it.status == DesktopServiceHealthChecker.Status.ONLINE } ->
                "shell-status-tone-success"
            else -> "shell-status-tone-muted"
        }
    }

    private data class LocaleOption(val locale: Locale) {
        fun matches(other: Locale): Boolean = locale.toLanguageTag() == other.toLanguageTag()

        override fun toString(): String {
            return locale.getDisplayName(locale).replaceFirstChar(Char::titlecase)
        }
    }
}
