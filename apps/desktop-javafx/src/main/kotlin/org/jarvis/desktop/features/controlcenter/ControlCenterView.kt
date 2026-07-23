package org.jarvis.desktop.features.controlcenter

import javafx.application.Platform
import javafx.geometry.Insets
import javafx.geometry.Pos
import javafx.scene.Node
import javafx.scene.control.Button
import javafx.scene.control.Label
import javafx.scene.control.ScrollPane
import javafx.scene.control.TextField
import javafx.scene.layout.FlowPane
import javafx.scene.layout.HBox
import javafx.scene.layout.Priority
import javafx.scene.layout.Region
import javafx.scene.layout.VBox
import org.jarvis.desktop.api.ApiClient
import org.jarvis.desktop.features.common.ShellPanelSupport
import org.jarvis.desktop.features.home.ActivityLine
import org.jarvis.desktop.features.home.AutomationData
import org.jarvis.desktop.features.home.ConnectionLine
import org.jarvis.desktop.features.home.FinanceData
import org.jarvis.desktop.features.home.FocusData
import org.jarvis.desktop.features.home.GlobalState
import org.jarvis.desktop.features.home.HealthData
import org.jarvis.desktop.features.home.HomeDashboardLoader
import org.jarvis.desktop.features.home.HomeMode
import org.jarvis.desktop.features.home.HomeRuntimeMapper
import org.jarvis.desktop.features.home.HomeSnapshot
import org.jarvis.desktop.features.home.MemoryLine
import org.jarvis.desktop.features.home.ResponsiveCardGrid
import org.jarvis.desktop.features.home.Section
import org.jarvis.desktop.features.home.TasksData
import org.jarvis.desktop.runtime.DesktopRuntimeMonitor
import org.jarvis.desktop.shell.ShellRoute
import org.jarvis.desktop.shell.ShellRouteContent
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Home dashboard — the daily-use landing screen.
 *
 * This is intentionally NOT a feature catalogue any more (feature discovery
 * lives in the sidebar, the Ctrl+K palette, and contextual links). Instead it
 * renders a task-first dashboard, top to bottom:
 *
 *   1. Global Jarvis state           4. Next tasks
 *   2. Voice / text quick interaction 5. Recent assistant activity
 *   3. Today's focus                  (secondary: finance, memory, automation, health)
 *
 * Rendering is split from loading: [render] is a *pure* function of an
 * immutable [HomeSnapshot] (FX thread, no I/O), while [HomeDashboardLoader]
 * aggregates the real read-models off the FX thread and calls back via
 * `Platform.runLater`. Every section shows a Loading skeleton / Ready / Empty /
 * Unavailable(+ local retry) state — never a blank region. Live global state
 * and recent activity come from the injected [DesktopRuntimeMonitor].
 *
 * New constructor params are DEFAULTED so existing call sites keep compiling;
 * the shell should pass its real [ApiClient] + [DesktopRuntimeMonitor].
 */
class ControlCenterView(
    private val onNavigate: (ShellRoute) -> Unit,
    apiClient: ApiClient = ApiClient(),
    private val runtimeMonitor: DesktopRuntimeMonitor = DesktopRuntimeMonitor(),
    private val loader: HomeDashboardLoader = HomeDashboardLoader(apiClient),
    private val onQuickTalk: () -> Unit = { onNavigate(ShellRoute.VOICE) },
    private val onQuickAsk: (String) -> Unit = { _ -> onNavigate(ShellRoute.BRAIN) },
    private val onSignIn: () -> Unit = { onNavigate(ShellRoute.SETTINGS) }
) : ScrollPane(), ShellRouteContent {

    private val timeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss").withZone(ZoneId.systemDefault())

    private val contentBox = VBox(SECTION_GAP).apply {
        styleClass += "shell-home-view"
        padding = Insets(24.0)
    }

    /** Reused across renders so the user's in-progress text/focus survives a background refresh. */
    private val promptField = TextField().apply {
        promptText = "Ask Jarvis anything, or type a command…"
        maxWidth = Double.MAX_VALUE
        setOnAction { submitAsk() }
        // A bare TextField has no programmatic name of its own; the "Ask Jarvis" card title
        // below is wired via labelFor, and this is the fallback if that lookup ever fails.
        accessibleText = "Ask Jarvis"
    }

    private var currentSnapshot: HomeSnapshot = HomeSnapshot.loading()
    private var listenerAttached = false

    private val runtimeListener: (DesktopRuntimeMonitor.Snapshot) -> Unit = { snap ->
        Platform.runLater {
            showSnapshot(
                currentSnapshot.copy(
                    globalState = HomeRuntimeMapper.globalState(snap),
                    recentActivity = HomeRuntimeMapper.activity(snap)
                )
            )
        }
    }

    init {
        styleClass += "shell-route-scroll"
        isFitToWidth = true
        hbarPolicy = ScrollPane.ScrollBarPolicy.NEVER
        vbarPolicy = ScrollPane.ScrollBarPolicy.AS_NEEDED
        content = contentBox

        val monitorSnapshot = runtimeMonitor.currentSnapshot()
        currentSnapshot = HomeSnapshot.loading(
            globalState = HomeRuntimeMapper.globalState(monitorSnapshot),
            recentActivity = HomeRuntimeMapper.activity(monitorSnapshot)
        )
        render(currentSnapshot)
    }

    override fun onRouteActivated() {
        if (!listenerAttached) {
            runtimeMonitor.addListener(runtimeListener)
            listenerAttached = true
        }
        reload()
    }

    override fun onRouteDeactivated() {
        // Detach while off-screen so the runtime monitor's health/event polls don't keep rebuilding
        // this dashboard's scene graph when the user is on another route. Re-attached on activation.
        if (listenerAttached) {
            runtimeMonitor.removeListener(runtimeListener)
            listenerAttached = false
        }
    }

    override fun onShellShutdown() {
        if (listenerAttached) {
            runtimeMonitor.removeListener(runtimeListener)
            listenerAttached = false
        }
        loader.shutdown()
    }

    /** Reset data sections to Loading, then kick a fresh background aggregation. */
    private fun reload() {
        val monitorSnapshot = runtimeMonitor.currentSnapshot()
        val base = currentSnapshot.copy(
            globalState = HomeRuntimeMapper.globalState(monitorSnapshot),
            recentActivity = HomeRuntimeMapper.activity(monitorSnapshot),
            todaysFocus = Section.Loading,
            nextTasks = Section.Loading,
            financeSummary = Section.Loading,
            recentMemory = Section.Loading,
            automationState = Section.Loading,
            healthSummary = Section.Loading
        )
        showSnapshot(base)
        loader.refresh(base) { snapshot -> showSnapshot(snapshot) }
    }

    private fun showSnapshot(snapshot: HomeSnapshot) {
        currentSnapshot = snapshot
        render(snapshot)
    }

    private fun submitAsk() {
        onQuickAsk(promptField.text?.trim().orEmpty())
    }

    // ---- pure rendering -----------------------------------------------------

    /**
     * Pure, FX-thread render of [snapshot] into the scene graph. No I/O and no
     * dependence on mutable state beyond the reusable [promptField]. Public so
     * fixtures can drive all ten dashboard states in tests.
     */
    fun render(snapshot: HomeSnapshot) {
        val children = ArrayList<Node>()
        children += header()
        modeBanner(snapshot.mode)?.let { children += it }
        children += globalStateCard(snapshot.globalState)
        children += quickInteractionCard()
        children += focusCard(snapshot.todaysFocus)
        children += primaryGrid(snapshot)
        children += sectionLabel("More")
        children += secondaryGrid(snapshot)
        contentBox.children.setAll(children)
    }

    private fun header(): Node {
        val title = Label("Control Center").apply { styleClass += "shell-page-title" }
        val subtitle = Label("Your assistant, tasks, finances, and system health at a glance.").apply {
            styleClass += "shell-page-subtitle"
            isWrapText = true
        }
        return VBox(4.0, title, subtitle)
    }

    private fun modeBanner(mode: HomeMode): Node? = when (mode) {
        HomeMode.NORMAL -> null
        HomeMode.OFFLINE -> banner(
            "Offline",
            "shell-status-tone-error",
            "Jarvis can't reach the backend right now. Retry once you're back online.",
            actionText = "Retry",
            action = ::reload
        )
        HomeMode.UNAUTHORIZED -> banner(
            "Signed out",
            "shell-status-tone-warning",
            "Sign in to load your dashboard — no data is shown while signed out.",
            actionText = "Sign in",
            action = onSignIn
        )
        HomeMode.DEMO -> banner(
            "Demo data",
            "shell-status-tone-info",
            "You're viewing clearly-labelled sample data. Real data returns for normal accounts.",
            actionText = null,
            action = null
        )
    }

    private fun banner(
        title: String,
        toneClass: String,
        message: String,
        actionText: String?,
        action: (() -> Unit)?
    ): Node {
        val pill = ShellPanelSupport.statusPill(title)
        ShellPanelSupport.applyTone(pill, toneClass)
        val text = Label(message).apply {
            styleClass += "shell-section-subtitle"
            isWrapText = true
            maxWidth = Double.MAX_VALUE
            HBox.setHgrow(this, Priority.ALWAYS)
        }
        val row = HBox(12.0, pill, text).apply { alignment = Pos.CENTER_LEFT }
        if (actionText != null && action != null) {
            row.children += actionButton(actionText, primary = true, action = action)
        }
        return VBox(row).apply {
            styleClass += "shell-section-card"
            maxWidth = Double.MAX_VALUE
        }
    }

    // ---- primary sections ---------------------------------------------------

    private fun globalStateCard(section: Section<GlobalState>): Node =
        sectionCard("Jarvis status", subtitle = null, section = section, onRetry = ::reload) { state ->
            val headline = Label(state.headline).apply {
                styleClass += "shell-section-subtitle"
                isWrapText = true
                maxWidth = Double.MAX_VALUE
            }
            val pills = FlowPane(10.0, 10.0)
            state.connections.forEach { pills.children += connectionPill(it) }
            VBox(12.0, headline, pills)
        }

    private fun connectionPill(line: ConnectionLine): Node {
        val pill = ShellPanelSupport.statusPill("${line.label} — ${displayName(line.state)}")
        ShellPanelSupport.applyTone(pill, toneFor(line.state))
        pill.isWrapText = true
        return pill
    }

    private fun quickInteractionCard(): Node {
        val title = Label("Ask Jarvis").apply {
            styleClass += "shell-section-title"
            labelFor = promptField
        }
        val subtitle = Label("Talk to Jarvis, or type a question to open a chat.").apply {
            styleClass += "shell-section-subtitle"
            isWrapText = true
        }
        HBox.setHgrow(promptField, Priority.ALWAYS)
        val actions = FlowPane(10.0, 10.0).apply {
            children += actionButton("Talk", primary = true, action = onQuickTalk)
            children += actionButton("Ask", primary = false, action = ::submitAsk)
        }
        return VBox(10.0, title, subtitle, promptField, actions).apply {
            styleClass += "shell-section-card"
            maxWidth = Double.MAX_VALUE
        }
    }

    private fun focusCard(section: Section<FocusData>): Node =
        sectionCard("Today's focus", subtitle = null, section = section, onRetry = ::reload) { data ->
            Label(data.text).apply {
                styleClass += "shell-placeholder-body"
                isWrapText = true
                maxWidth = Double.MAX_VALUE
            }
        }

    private fun primaryGrid(snapshot: HomeSnapshot): Node = ResponsiveCardGrid(minColumnWidth = 380.0).apply {
        children += tasksCard(snapshot.nextTasks)
        children += activityCard(snapshot.recentActivity)
    }

    private fun tasksCard(section: Section<TasksData>): Node =
        sectionCard("Next tasks", subtitle = null, section = section, onRetry = ::reload) { data ->
            val box = VBox(8.0)
            box.children += Label("${data.openCount} open · ${data.doneCount} done").apply {
                styleClass += "shell-section-subtitle"
            }
            if (data.soonest.isEmpty()) {
                box.children += Label("No upcoming tasks with due dates.").apply { styleClass += "shell-placeholder-body" }
            }
            data.soonest.forEach { box.children += taskRow(it) }
            box
        }

    private fun taskRow(task: org.jarvis.desktop.features.home.TaskLine): Node {
        val title = Label(task.title).apply {
            isWrapText = true
            maxWidth = Double.MAX_VALUE
            HBox.setHgrow(this, Priority.ALWAYS)
        }
        val row = HBox(10.0, title).apply { alignment = Pos.CENTER_LEFT }
        if (task.recurring) {
            // A bare "↻" glyph is not reliably announced by a screen reader on its own.
            row.children += Label("↻").apply {
                styleClass += "shell-section-subtitle"
                accessibleText = "Recurring"
            }
        }
        task.due?.let { row.children += Label(it).apply { styleClass += "shell-section-subtitle" } }
        val pill = ShellPanelSupport.statusPill(task.priority)
        ShellPanelSupport.applyTone(pill, priorityTone(task.priority))
        row.children += pill
        return row
    }

    private fun activityCard(section: Section<List<ActivityLine>>): Node =
        sectionCard("Recent activity", subtitle = null, section = section, onRetry = ::reload) { events ->
            val box = VBox(10.0)
            events.forEach { box.children += activityTile(it) }
            box
        }

    private fun activityTile(event: ActivityLine): Node {
        val meta = "${timeFormatter.format(event.timestamp)} · ${displayName(event.source)} · ${displayName(event.severity)}"
        val tile = VBox(4.0)
        tile.children += Label(meta).apply { styleClass += "shell-section-subtitle" }
        tile.children += Label(event.title).apply {
            isWrapText = true
            maxWidth = Double.MAX_VALUE
        }
        if (event.details.isNotBlank()) {
            tile.children += Label(event.details).apply {
                styleClass += "shell-placeholder-body"
                isWrapText = true
                maxWidth = Double.MAX_VALUE
            }
        }
        return tile
    }

    // ---- secondary sections -------------------------------------------------

    private fun secondaryGrid(snapshot: HomeSnapshot): Node = ResponsiveCardGrid(minColumnWidth = 300.0).apply {
        children += financeCard(snapshot.financeSummary)
        children += memoryCard(snapshot.recentMemory)
        children += automationCard(snapshot.automationState)
        children += healthCard(snapshot.healthSummary)
    }

    private fun financeCard(section: Section<FinanceData>): Node =
        sectionCard("Spending this month", subtitle = null, section = section, onRetry = ::reload) { data ->
            VBox(
                6.0,
                Label(formatCurrency(data.amount, data.currency)).apply { styleClass += "shell-section-title" },
                Label("${data.monthLabel} · ${data.count} transaction(s)").apply { styleClass += "shell-section-subtitle" }
            )
        }

    private fun memoryCard(section: Section<List<MemoryLine>>): Node =
        sectionCard("Recent memory", subtitle = null, section = section, onRetry = ::reload) { items ->
            val box = VBox(10.0)
            items.forEach { box.children += memoryRow(it) }
            box
        }

    private fun memoryRow(item: MemoryLine): Node {
        val heading = if (item.pinned) "📌 ${item.title}" else item.title
        val row = VBox(3.0)
        row.children += Label(heading).apply {
            isWrapText = true
            maxWidth = Double.MAX_VALUE
        }
        if (item.snippet.isNotBlank()) {
            row.children += Label(item.snippet).apply {
                styleClass += "shell-placeholder-body"
                isWrapText = true
                maxWidth = Double.MAX_VALUE
            }
        }
        row.children += Label(item.source).apply { styleClass += "shell-section-subtitle" }
        return row
    }

    private fun automationCard(section: Section<AutomationData>): Node =
        sectionCard("Automation", subtitle = null, section = section, onRetry = ::reload) { data ->
            val pill = ShellPanelSupport.statusPill(if (data.enabledCount > 0) "Active" else "Idle")
            ShellPanelSupport.applyTone(pill, if (data.enabledCount > 0) "shell-status-tone-success" else "shell-status-tone-muted")
            VBox(
                6.0,
                Label("${data.enabledCount} of ${data.totalCount} rule(s) enabled").apply { styleClass += "shell-section-title" },
                pill
            )
        }

    private fun healthCard(section: Section<HealthData>): Node =
        sectionCard("Service health", subtitle = null, section = section, onRetry = ::reload) { data ->
            val box = VBox(8.0)
            box.children += Label("${data.healthyCount}/${data.totalCount} reachable").apply {
                styleClass += "shell-section-title"
            }
            if (data.down.isNotEmpty()) {
                box.children += Label("Down: ${data.down.joinToString(", ")}").apply {
                    styleClass += "shell-section-subtitle"
                    isWrapText = true
                    maxWidth = Double.MAX_VALUE
                }
            }
            data.services.forEach { box.children += healthRow(it) }
            box
        }

    private fun healthRow(line: org.jarvis.desktop.features.home.HealthLine): Node {
        val name = Label(line.name).apply {
            isWrapText = true
            maxWidth = Double.MAX_VALUE
            HBox.setHgrow(this, Priority.ALWAYS)
        }
        val pill = ShellPanelSupport.statusPill(line.level.label)
        // PROTECTED renders info-tone (never green success) — honesty preserved via StatusLevel.
        ShellPanelSupport.applyTone(pill, line.level.toneStyleClass)
        return HBox(10.0, name, pill).apply { alignment = Pos.CENTER_LEFT }
    }

    // ---- section shell ------------------------------------------------------

    /**
     * Builds a shell-section-card whose body reflects [section]'s state. There
     * is never a blank body: Loading -> stable skeleton, Ready -> [ready],
     * Empty -> note, Unavailable -> reason + a LOCAL retry button ([onRetry]).
     */
    private fun <T> sectionCard(
        title: String,
        subtitle: String?,
        section: Section<T>,
        onRetry: () -> Unit,
        ready: (T) -> Node
    ): VBox {
        val card = VBox(12.0).apply {
            styleClass += "shell-section-card"
            maxWidth = Double.MAX_VALUE
        }
        card.children += Label(title).apply { styleClass += "shell-section-title" }
        subtitle?.let {
            card.children += Label(it).apply {
                styleClass += "shell-section-subtitle"
                isWrapText = true
            }
        }
        card.children += when (section) {
            is Section.Loading -> skeleton()
            is Section.Ready -> ready(section.data)
            is Section.Empty -> emptyBody(section.note)
            is Section.Unavailable -> unavailableBody(section.reason, onRetry)
        }
        return card
    }

    private fun skeleton(): Node = VBox(8.0, skeletonBar(220.0), skeletonBar(320.0), skeletonBar(180.0))

    private fun skeletonBar(width: Double): Region = Region().apply {
        // Reuse the pill surface so a skeleton reads as a filled bar without new CSS.
        styleClass.addAll("shell-status-pill", "home-skeleton")
        prefWidth = width
        maxWidth = width
        minHeight = 14.0
        prefHeight = 14.0
    }

    private fun emptyBody(note: String): Node = Label(note).apply {
        styleClass += "shell-placeholder-body"
        isWrapText = true
        maxWidth = Double.MAX_VALUE
    }

    private fun unavailableBody(reason: String, onRetry: () -> Unit): Node {
        // When the section is unavailable because the user is signed out, a "Retry" button is a dead
        // end — offer "Sign in" (matching the top banner) so the local action actually resolves it.
        val isAuth = reason.contains("Sign in", ignoreCase = true)
        val action = if (isAuth) {
            actionButton("Sign in", primary = true, action = onSignIn)
        } else {
            actionButton("Retry", primary = false, action = onRetry)
        }
        return VBox(
            8.0,
            Label(reason).apply {
                styleClass += "shell-placeholder-body"
                isWrapText = true
                maxWidth = Double.MAX_VALUE
            },
            action
        )
    }

    // ---- small helpers ------------------------------------------------------

    private fun sectionLabel(text: String): Node = Label(text).apply {
        styleClass += "shell-page-subtitle"
    }

    private fun actionButton(text: String, primary: Boolean, action: () -> Unit): Button = Button(text).apply {
        styleClass += "shell-action-button"
        if (primary) styleClass += "shell-action-button-primary"
        setOnAction { action() }
    }

    private fun formatCurrency(amount: Double, currency: String): String {
        val formatted = String.format("%,.2f", amount)
        return if (currency.isBlank()) formatted else "$formatted $currency"
    }

    private fun priorityTone(priority: String): String = when (priority.uppercase()) {
        "URGENT" -> "shell-status-tone-error"
        "HIGH" -> "shell-status-tone-warning"
        "MEDIUM" -> "shell-status-tone-info"
        else -> "shell-status-tone-muted"
    }

    private fun toneFor(state: DesktopRuntimeMonitor.ConnectionState): String = when (state) {
        DesktopRuntimeMonitor.ConnectionState.CONNECTED -> "shell-status-tone-success"
        DesktopRuntimeMonitor.ConnectionState.CONNECTING -> "shell-status-tone-info"
        DesktopRuntimeMonitor.ConnectionState.DEGRADED -> "shell-status-tone-warning"
        DesktopRuntimeMonitor.ConnectionState.DISCONNECTED,
        DesktopRuntimeMonitor.ConnectionState.ERROR -> "shell-status-tone-error"
        DesktopRuntimeMonitor.ConnectionState.UNKNOWN -> "shell-status-tone-muted"
    }

    private fun displayName(state: DesktopRuntimeMonitor.ConnectionState): String =
        state.name.lowercase().replaceFirstChar(Char::titlecase)

    private fun displayName(severity: DesktopRuntimeMonitor.EventSeverity): String =
        severity.name.lowercase().replaceFirstChar(Char::titlecase)

    private fun displayName(source: DesktopRuntimeMonitor.EventSource): String =
        source.name.lowercase().split("_").joinToString(" ") { it.replaceFirstChar(Char::titlecase) }

    private companion object {
        private const val SECTION_GAP = 18.0
    }
}
