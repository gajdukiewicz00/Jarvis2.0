package org.jarvis.desktop.ui.tabs

import javafx.application.Platform
import javafx.geometry.Insets
import javafx.scene.control.*
import javafx.scene.layout.FlowPane
import javafx.scene.layout.VBox
import org.jarvis.desktop.api.ApiClient
import org.jarvis.desktop.service.SystemControlService
import org.slf4j.LoggerFactory
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * PC Control tab.
 *
 * ## Threading model (WAVE 0.1)
 *
 * Every capability probe (`which`/`checkDependencies`), local desktop command
 * (`pactl`/`playerctl`/`xdotool`/`notify-send` subprocesses via
 * [SystemControlService], each up to a 6 s `waitFor` and `lockScreen` an
 * unbounded one) and the "Send to Orchestrator" HTTP round-trip
 * ([ApiClient.post], up to 10 s connect + 10 s read) used to run **directly on
 * the JavaFX Application Thread** inside the button handlers and in `init`.
 * That froze the UI for 10-20 s.
 *
 * All of that blocking work now runs on a bounded background executor
 * ([worker]); the FX thread only ever schedules work and applies results via
 * [Platform.runLater]. This mirrors the shell feature views
 * (`AnalyticsView`, `DiagnosticsView`).
 *
 * ### Cancellation / disposal
 *  - [generation] is bumped on [onRouteDeactivated] and [dispose]; every
 *    background task captures the generation at submit time and any result
 *    whose generation is stale (the user navigated away / the tab was
 *    disposed) is dropped instead of touching the scene graph.
 *  - Outstanding futures are tracked in [pending] and cancelled on
 *    deactivation/disposal.
 *  - [disposed] short-circuits new work and [dispose] shuts the executor down.
 *  - [lastStatusSeq] makes the shared status label "latest-intent wins": a
 *    late-completing older operation (e.g. a background capability refresh)
 *    can never clobber a newer user action's status message. Only the
 *    transient status *message* is generation+sequence-gated; control
 *    re-enable and capability truth are merely disposed-gated ([runIfLive]),
 *    so no control is ever left stuck disabled after navigating away.
 */
class PcControlTab(private val apiClient: ApiClient) {
    val tab = Tab("PC Control")
    private val statusLabel = Label("")
    private val retryLink = Hyperlink("Retry").apply {
        isVisible = false
        isManaged = false
    }
    private val dependencySummaryLabel = Label("").apply {
        isWrapText = true
        style = "-fx-text-fill: #455a64;"
    }
    private val refreshButton = Button("Refresh capabilities")
    private val systemControl = SystemControlService()
    private val logger = LoggerFactory.getLogger(PcControlTab::class.java)
    private var missingDeps: Set<String> = emptySet()

    private val worker: ScheduledExecutorService =
        Executors.newScheduledThreadPool(BACKGROUND_THREADS) { runnable ->
            Thread(runnable, "jarvis-desktop-pc-control").apply { isDaemon = true }
        }

    @Volatile
    private var disposed = false
    private val generation = AtomicLong(0L)
    private val statusSeq = AtomicLong(0L)

    @Volatile
    private var lastStatusSeq = 0L
    private val pending: MutableSet<Future<*>> =
        java.util.Collections.newSetFromMap(java.util.concurrent.ConcurrentHashMap<Future<*>, Boolean>())
    private val gatedSections = mutableListOf<Pair<VBox, String>>()

    init {
        val content = VBox(15.0).apply {
            padding = Insets(20.0)
        }

        // Title
        content.children.add(Label("🖥️ PC Control").apply {
            style = "-fx-font-size: 20px; -fx-font-weight: bold;"
        })

        // Status label + inline retry affordance (hidden until a timeout occurs)
        statusLabel.style = "-fx-font-weight: bold;"
        content.children.add(statusLabel)
        content.children.add(retryLink)
        content.children.add(dependencySummaryLabel)

        refreshButton.setOnAction { refresh() }
        content.children.add(refreshButton)

        // === Volume Control ===
        content.children.add(gatedSection(createSection("🔊 Volume", createVolumeControls()), "pactl"))

        // === Media Control ===
        content.children.add(gatedSection(createSection("🎵 Media", createMediaControls()), "playerctl"))

        // === Applications ===
        content.children.add(createSection("📱 Apps", createAppControls()))

        // === Hotkeys ===
        content.children.add(gatedSection(createSection("⌨️ Hotkeys", createHotkeyControls()), "xdotool"))

        // === Windows ===
        content.children.add(gatedSection(createSection("🪟 Windows", createWindowControls()), "xdotool"))

        // === Scenarios ===
        content.children.add(createSection("🎯 Scenarios", createScenarioControls()))

        // === Text Command (for orchestrator integration) ===
        content.children.add(createSection("💬 Text Command", createTextCommandBox()))

        tab.content = ScrollPane(content).apply {
            isFitToWidth = true
        }
        tab.isClosable = false

        // Probe capabilities OFF the FX thread — this previously blocked `init`
        // with six sequential `which` subprocess spawns.
        checkDependencies()
    }

    fun refresh() {
        checkDependencies()
    }

    /**
     * Navigating away: discard any in-flight result (bump [generation]) and
     * cancel pending futures. The executor stays alive so re-activation works.
     */
    fun onRouteDeactivated() {
        generation.incrementAndGet()
        cancelPending()
    }

    /** Final teardown: stop accepting work, cancel in-flight tasks, release the executor. */
    fun dispose() {
        if (disposed) return
        disposed = true
        generation.incrementAndGet()
        cancelPending()
        worker.shutdownNow()
    }

    private fun cancelPending() {
        val snapshot = pending.toList()
        pending.clear()
        snapshot.forEach { it.cancel(true) }
    }

    private fun createSection(title: String, controls: FlowPane): VBox {
        return VBox(8.0).apply {
            children.add(Label(title).apply {
                style = "-fx-font-size: 14px; -fx-font-weight: bold; -fx-text-fill: #555;"
            })
            children.add(controls)
            children.add(Separator())
        }
    }

    private fun createVolumeControls(): FlowPane {
        return FlowPane(10.0, 10.0).apply {
            children.addAll(
                actionButton("🔊 Vol +10", "Volume +10%") { systemControl.changeVolume(10, "+") },
                actionButton("🔉 Vol -10", "Volume -10%") { systemControl.changeVolume(10, "-") },
                actionButton("🔇 Mute", "Mute toggle") { systemControl.toggleMute() },
                actionButton("🔈 Vol 30%", "Volume 30%") { systemControl.setVolume(30) },
                actionButton("🔊 Vol 70%", "Volume 70%") { systemControl.setVolume(70) }
            )
        }
    }

    private fun createMediaControls(): FlowPane {
        return FlowPane(10.0, 10.0).apply {
            children.addAll(
                actionButton("⏮️ Prev", "Previous track") { systemControl.mediaControl("PREV") },
                actionButton("⏯️ Play/Pause", "Play/Pause") { systemControl.mediaControl("PLAY_PAUSE") },
                actionButton("⏭️ Next", "Next track") { systemControl.mediaControl("NEXT") },
                actionButton("⏹️ Stop", "Stop") { systemControl.mediaControl("STOP") }
            )
        }
    }

    private fun createAppControls(): FlowPane {
        return FlowPane(10.0, 10.0).apply {
            children.addAll(
                actionButton("🌐 Browser", "Opening Browser") { systemControl.openApp("browser") },
                actionButton("▶️ YouTube", "Opening YouTube") { systemControl.openApp("youtube") },
                actionButton("💻 VS Code", "Opening VS Code") { systemControl.openApp("code") },
                actionButton("🧠 IntelliJ", "Opening IntelliJ") { systemControl.openApp("idea") },
                actionButton("🎵 Spotify", "Opening Spotify") { systemControl.openApp("spotify") },
                actionButton("✈️ Telegram", "Opening Telegram") { systemControl.openApp("telegram") },
                actionButton("💬 Discord", "Opening Discord") { systemControl.openApp("discord") },
                actionButton("📁 Files", "Opening Files") { systemControl.openApp("nautilus") },
                actionButton("🖥️ Terminal", "Opening Terminal") { systemControl.openApp("terminal") }
            )
        }
    }

    private fun createHotkeyControls(): FlowPane {
        return FlowPane(10.0, 10.0).apply {
            children.addAll(
                actionButton("Alt+Tab", "Alt+Tab") { systemControl.executeHotkey("alt+Tab") },
                actionButton("Super (Menu)", "Super key") { systemControl.executeHotkey("super") },
                actionButton("Super+D (Desktop)", "Show Desktop") { systemControl.executeHotkey("super+d") },
                actionButton("Copy (Ctrl+C)", "Copy") { systemControl.executeHotkey("ctrl+c") },
                actionButton("Paste (Ctrl+V)", "Paste") { systemControl.executeHotkey("ctrl+v") }
            )
        }
    }

    private fun createWindowControls(): FlowPane {
        return FlowPane(10.0, 10.0).apply {
            children.addAll(
                actionButton("➖ Minimize", "Minimize") { systemControl.windowAction("MINIMIZE") },
                actionButton("⬜ Maximize", "Maximize") { systemControl.windowAction("MAXIMIZE") },
                actionButton("⛶ Fullscreen", "Fullscreen") { systemControl.windowAction("FULLSCREEN") },
                actionButton("🔒 Lock Screen", "Lock Screen") { systemControl.lockScreen() }
            )
        }
    }

    private fun createScenarioControls(): FlowPane {
        return FlowPane(10.0, 10.0).apply {
            children.addAll(
                actionButton("💼 Work Mode", "Work Mode") { systemControl.executeScenario("work") },
                actionButton("🎬 Rest Mode", "Rest Mode") { systemControl.executeScenario("rest") },
                actionButton("🧘 Focus Mode", "Focus Mode") { systemControl.executeScenario("focus") },
                actionButton("🔔 Test Notification", "Notification") {
                    systemControl.showNotification("Jarvis", "PC Control is working! ✓")
                }
            )
        }
    }

    private fun createTextCommandBox(): FlowPane {
        val cmdField = TextField().apply {
            promptText = "Enter command (e.g., 'прибавь громкость')"
            prefWidth = 350.0
        }

        val sendBtn = Button("Send to Orchestrator")
        sendBtn.setOnAction { sendCommand(cmdField, sendBtn) }

        return FlowPane(10.0, 10.0).apply {
            children.addAll(cmdField, sendBtn)
        }
    }

    /** Build an action button whose blocking work runs off the FX thread. */
    private fun actionButton(label: String, description: String, action: () -> Result<Unit>): Button {
        val button = Button(label)
        button.prefWidth = 130.0
        button.setOnAction { executeAction(button, description, action) }
        return button
    }

    /**
     * Run a local desktop-control [action] on the background executor. Only the
     * originating [button] is disabled while in flight; the rest of the screen
     * stays live. The result (or a timeout + retry) is applied on the FX thread.
     */
    private fun executeAction(button: Button, description: String, action: () -> Result<Unit>) {
        if (disposed) return
        val gen = generation.get()
        logger.info("Executing: {}", description)
        hideRetry()
        val seq = nextStatusSeq()
        button.isDisable = true
        showLoading("⏳ $description…")
        launchGuarded(
            gen = gen,
            seq = seq,
            timeoutMs = ACTION_TIMEOUT_MS,
            work = { runCatching { action() }.getOrElse { Result.failure(it) } },
            onAlwaysFx = { button.isDisable = false },
            onResultStatusFx = { result ->
                if (result.isSuccess) {
                    showStatus("✓ $description", true)
                } else {
                    showStatus("✗ $description: ${result.exceptionOrNull()?.message}", false)
                }
            },
            onTimeoutAlwaysFx = { button.isDisable = false },
            onTimeoutStatusFx = { showRetryableTimeout(description) { executeAction(button, description, action) } }
        )
    }

    /**
     * POST the typed command to the orchestrator off the FX thread. On success
     * the field clears; on failure the typed text is preserved so the user can
     * retry (matches the pre-existing behaviour).
     */
    private fun sendCommand(cmdField: TextField, sendBtn: Button) {
        if (disposed) return
        val text = cmdField.text
        if (text.isBlank()) return
        val gen = generation.get()
        hideRetry()
        val seq = nextStatusSeq()
        sendBtn.isDisable = true
        showLoading("⏳ Sending: $text…")
        val payload = """{"text": "$text"}"""
        launchGuarded(
            gen = gen,
            seq = seq,
            timeoutMs = COMMAND_TIMEOUT_MS,
            work = { runCatching { apiClient.post("/orchestrator/execute", payload) } },
            onAlwaysFx = { sendBtn.isDisable = false },
            onResultStatusFx = { result ->
                result.fold(
                    onSuccess = {
                        showStatus("✓ Command sent: $text", true)
                        cmdField.clear()
                    },
                    onFailure = { e -> showStatus("✗ Failed: ${e.message}", false) }
                )
            },
            onTimeoutAlwaysFx = { sendBtn.isDisable = false },
            onTimeoutStatusFx = { showRetryableTimeout("Command send") { sendCommand(cmdField, sendBtn) } }
        )
    }

    private fun checkDependencies() {
        if (disposed) return
        val gen = generation.get()
        hideRetry()
        val seq = nextStatusSeq()
        refreshButton.isDisable = true
        showLoading("Checking desktop control capabilities...")
        launchGuarded(
            gen = gen,
            seq = seq,
            timeoutMs = DEP_CHECK_TIMEOUT_MS,
            work = { runCatching { systemControl.checkDependencies() } },
            onAlwaysFx = { result ->
                refreshButton.isDisable = false
                result.onSuccess { applyDependencyTruth(it) }
            },
            onResultStatusFx = { result ->
                result.fold(
                    onSuccess = { showDependencyStatus(it) },
                    onFailure = { e -> showStatus("✗ Capability check failed: ${e.message}", false) }
                )
            },
            onTimeoutAlwaysFx = { refreshButton.isDisable = false },
            onTimeoutStatusFx = { showRetryableTimeout("Capability check", ::checkDependencies) }
        )
    }

    /**
     * Core off-thread runner shared by every action path.
     *
     * @param onAlwaysFx generation-gated FX side effects that must always run
     *   when the operation resolves for the current view (e.g. re-enabling a
     *   control, updating capability truth). Receives the work result.
     * @param onResultStatusFx sequence-gated status *message* update — dropped
     *   if a newer operation has since started, so a late result never
     *   overwrites a newer one.
     */
    private fun <R> launchGuarded(
        gen: Long,
        seq: Long,
        timeoutMs: Long,
        work: () -> R,
        onAlwaysFx: (R) -> Unit,
        onResultStatusFx: (R) -> Unit,
        onTimeoutAlwaysFx: () -> Unit,
        onTimeoutStatusFx: () -> Unit
    ) {
        val settled = AtomicBoolean(false)
        val timeoutFuture = schedule(timeoutMs) {
            if (settled.compareAndSet(false, true)) {
                runIfLive { onTimeoutAlwaysFx() }
                applyStatusUpdate(gen, seq) { onTimeoutStatusFx() }
            }
        }
        submit {
            val result = work()
            if (settled.compareAndSet(false, true)) {
                timeoutFuture?.cancel(false)
                runIfLive { onAlwaysFx(result) }
                applyStatusUpdate(gen, seq) { onResultStatusFx(result) }
            }
        }
    }

    // ==================== Background executor plumbing ====================

    private fun submit(task: () -> Unit) {
        if (disposed) return
        try {
            // Explicit Runnable avoids Kotlin's Runnable/Callable SAM ambiguity on submit().
            track(worker.submit(Runnable { guardedRun(task) }))
        } catch (e: RejectedExecutionException) {
            logger.debug("PC control worker rejected task (shutting down): {}", e.message)
        }
    }

    private fun schedule(delayMs: Long, task: () -> Unit): Future<*>? {
        if (disposed) return null
        return try {
            worker.schedule(Runnable { guardedRun(task) }, delayMs, TimeUnit.MILLISECONDS)
                .also { track(it) }
        } catch (e: RejectedExecutionException) {
            null
        }
    }

    private fun guardedRun(task: () -> Unit) {
        try {
            task()
        } catch (t: Throwable) {
            if (t is InterruptedException) {
                Thread.currentThread().interrupt()
            }
            logger.warn("PC control background task failed: {}", t.message)
        }
    }

    private fun track(future: Future<*>) {
        pending.removeIf { it.isDone }
        pending.add(future)
    }

    // ==================== FX-thread update guards ====================

    /**
     * Runs [block] on the FX thread as long as the tab is not disposed. Used for
     * lifecycle cleanup (re-enabling a control, applying capability truth) that
     * must happen even if the user navigated away, so no control is left stuck
     * disabled — but never after teardown.
     */
    private fun runIfLive(block: () -> Unit) {
        Platform.runLater {
            if (!disposed) {
                block()
            }
        }
    }

    /**
     * Runs [block] on the FX thread only if the view is live AND [seq] is not
     * older than the newest status write — "latest intent wins" for the shared
     * status label.
     */
    private fun applyStatusUpdate(gen: Long, seq: Long, block: () -> Unit) {
        Platform.runLater {
            if (disposed || gen != generation.get()) return@runLater
            if (seq < lastStatusSeq) return@runLater
            lastStatusSeq = seq
            block()
        }
    }

    /** Reserve the newest status sequence (called on the FX thread at action start). */
    private fun nextStatusSeq(): Long {
        val seq = statusSeq.incrementAndGet()
        lastStatusSeq = seq
        return seq
    }

    // ==================== Status + capability rendering ====================

    private fun showLoading(message: String) {
        statusLabel.text = message
        statusLabel.style = "-fx-text-fill: #1565c0; -fx-font-weight: bold;"
    }

    private fun showStatus(message: String, success: Boolean) {
        statusLabel.text = message
        statusLabel.style = if (success) {
            "-fx-text-fill: #2e7d32; -fx-font-weight: bold;"
        } else {
            "-fx-text-fill: #c62828; -fx-font-weight: bold;"
        }
    }

    private fun showRetryableTimeout(description: String, retry: () -> Unit) {
        showStatus("⌛ $description timed out — the backend did not respond.", false)
        retryLink.setOnAction {
            hideRetry()
            retry()
        }
        retryLink.isVisible = true
        retryLink.isManaged = true
    }

    private fun hideRetry() {
        retryLink.onAction = null
        retryLink.isVisible = false
        retryLink.isManaged = false
    }

    /** Capability truth (always applied): missing set, summary line, section gates. */
    private fun applyDependencyTruth(deps: Map<String, Boolean>) {
        missingDeps = deps.filter { !it.value }.keys
        val availableDeps = deps.filterValues { it }.keys
        dependencySummaryLabel.text = when {
            deps.isEmpty() -> "No capability probes are registered for this desktop control helper."
            availableDeps.isEmpty() -> "No supported desktop automation utilities were detected on this machine."
            missingDeps.isEmpty() -> "Utilities ready: ${availableDeps.sorted().joinToString()}"
            else -> "Utilities ready: ${availableDeps.sorted().joinToString()} | Missing: ${missingDeps.sorted().joinToString()}"
        }
        applyAllSectionGates()
    }

    /** Transient status message derived from the capability probe. */
    private fun showDependencyStatus(deps: Map<String, Boolean>) {
        val availableDeps = deps.filterValues { it }.keys
        val missing = deps.filter { !it.value }.keys
        when {
            availableDeps.isEmpty() ->
                showStatus("⚠️ No supported desktop automation utilities detected", false)
            missing.isNotEmpty() -> {
                showStatus(
                    "⚠️ Missing: ${missing.joinToString()}. Install: sudo apt install ${missing.joinToString(" ")}",
                    false
                )
                logger.warn("Missing utilities: {}. Install with: sudo apt install {}", missing, missing.joinToString(" "))
            }
            else -> showStatus("✓ Desktop control helper is ready", true)
        }
    }

    private fun gatedSection(section: VBox, requiredUtility: String): VBox {
        gatedSections.add(section to requiredUtility)
        applySectionGate(section, requiredUtility)
        return section
    }

    private fun applySectionGate(section: VBox, requiredUtility: String) {
        val missing = requiredUtility in missingDeps
        section.isDisable = missing
        section.opacity = if (missing) 0.5 else 1.0
    }

    private fun applyAllSectionGates() {
        gatedSections.forEach { (section, utility) -> applySectionGate(section, utility) }
    }

    companion object {
        private const val BACKGROUND_THREADS = 3
        private const val ACTION_TIMEOUT_MS = 8_000L
        private const val COMMAND_TIMEOUT_MS = 12_000L
        private const val DEP_CHECK_TIMEOUT_MS = 10_000L
    }
}
