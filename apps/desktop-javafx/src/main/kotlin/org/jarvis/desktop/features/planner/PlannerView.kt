package org.jarvis.desktop.features.planner

import javafx.application.Platform
import javafx.beans.value.ChangeListener
import javafx.collections.FXCollections
import javafx.geometry.Insets
import javafx.geometry.Pos
import javafx.scene.Node
import javafx.scene.control.Button
import javafx.scene.control.ComboBox
import javafx.scene.control.ContextMenu
import javafx.scene.control.DatePicker
import javafx.scene.control.Label
import javafx.scene.control.ListView
import javafx.scene.control.Menu
import javafx.scene.control.MenuItem
import javafx.scene.control.ScrollPane
import javafx.scene.control.SelectionMode
import javafx.scene.control.SeparatorMenuItem
import javafx.scene.control.TextField
import javafx.scene.control.Toggle
import javafx.scene.control.ToggleButton
import javafx.scene.control.ToggleGroup
import javafx.scene.input.KeyCode
import javafx.scene.input.KeyEvent
import javafx.scene.layout.BorderPane
import javafx.scene.layout.FlowPane
import javafx.scene.layout.HBox
import javafx.scene.layout.Priority
import javafx.scene.layout.Region
import javafx.scene.layout.VBox
import javafx.util.Callback
import org.jarvis.desktop.api.ApiClient
import org.jarvis.desktop.components.ScrollableDialog
import org.jarvis.desktop.features.common.ShellPanelSupport
import org.jarvis.desktop.features.planner.PlannerReadModel.TodoTask
import org.jarvis.desktop.shell.DeepLinkTarget
import org.jarvis.desktop.shell.ShellRouteContent
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The daily-use planner screen: a single virtualized task list with client-side
 * views, search and filters over the full snapshot the backend returns.
 *
 * Structure — this control IS the app-wide scroll shell (so [org.jarvis.desktop.shell.ShellRoot]
 * shows it as-is, no double wrap), configured fit-to-viewport so it never scrolls
 * itself; a [BorderPane] owns the real layout:
 *  - TOP  (fixed): header + quick-add row + view switcher + wrapping filter row.
 *  - CENTER: a [ListView] of tasks — JavaFX virtualizes its cells, so 10 or 10,000
 *    tasks cost the same handful of [PlannerTaskCell]s instead of N card nodes.
 *  - BOTTOM: a compact metrics + status line.
 *
 * All blocking task I/O runs on a single worker thread through [PlannerTaskService];
 * the UI is only ever touched via [Platform.runLater]. View switching, search and
 * filtering are pure [PlannerFilter] passes with no network at all.
 */
class PlannerView(
    apiClient: ApiClient,
    private val readModel: PlannerTaskService = PlannerReadModelService(PlannerReadModel(apiClient)),
    private val clock: Clock = Clock.systemDefaultZone(),
) : ScrollPane(), ShellRouteContent, DeepLinkTarget {

    /** Deep-link from the sidebar (Planner → Today/Focus/Upcoming/All/Completed). */
    override fun applyViewHint(hint: String) {
        PlannerViewMode.entries.firstOrNull { it.name.equals(hint, ignoreCase = true) }
            ?.let { selectView(it) }
    }

    private val zone: ZoneId = clock.zone
    private val worker = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "jarvis-desktop-app-planner").apply { isDaemon = true }
    }
    private val refreshInFlight = AtomicBoolean(false)
    private val actionInFlight = AtomicBoolean(false)
    private val dueFormatter = DateTimeFormatter.ofPattern("MMM d, HH:mm").withZone(zone)
    private val updatedFormatter = DateTimeFormatter.ofPattern("HH:mm:ss").withZone(zone)

    /** The full, last-loaded snapshot. The visible [items] is always a pure projection of this. */
    private var allTasks: List<TodoTask> = emptyList()
    private var currentView: PlannerViewMode = PlannerViewMode.DEFAULT

    private val items = FXCollections.observableArrayList<TodoTask>()
    private val taskListView = ListView(items).apply {
        styleClass += "planner-task-list"
        placeholder = Label("No tasks in this view. Add one above, or switch views.")
        maxHeight = Double.MAX_VALUE
        selectionModel.selectionMode = SelectionMode.SINGLE
        // Bare virtualized list — give the container itself a name distinct from its rows.
        accessibleText = "Planner task list"
    }

    // ---- top: quick add ----
    // None of the quick-add / filter controls below have a persistent on-screen Label (the row
    // is prompt-text only, by design), so accessibleText is the only programmatic name a screen
    // reader gets for them — set explicitly rather than relying on promptText (JavaFX does not
    // expose TextField/ComboBox prompt text as the accessible name).
    private val titleField = TextField().apply {
        promptText = "Add a task title"
        prefColumnCount = 22
        styleClass += "planner-title-field"
        accessibleText = "Task title"
    }
    private val priorityCombo = ComboBox<String>().apply {
        items.addAll(PRIORITIES)
        value = DEFAULT_PRIORITY
        accessibleText = "Priority"
    }
    private val dueDatePicker = DatePicker().apply {
        promptText = "Due date"
        accessibleText = "Due date"
    }
    private val addButton = Button("Add task").apply { styleClass.addAll("shell-action-button", "shell-action-button-primary") }
    private val refreshButton = Button("Refresh").apply { styleClass += "shell-action-button" }

    // ---- top: filters ----
    private val searchField = TextField().apply {
        promptText = "Search tasks"
        prefColumnCount = 18
        styleClass += "planner-search-field"
        accessibleText = "Search tasks"
    }
    private val priorityFilterCombo = ComboBox<String>().apply {
        items.addAll(listOf(ANY_PRIORITY) + PRIORITIES)
        value = ANY_PRIORITY
        accessibleText = "Filter by priority"
    }
    private val tagFilterCombo = ComboBox<String>().apply {
        items.add(ANY_TAG)
        value = ANY_TAG
        accessibleText = "Filter by tag"
    }
    private val clearFiltersButton = Button("Clear").apply { styleClass += "shell-action-button" }

    private val viewGroup = ToggleGroup()
    private val viewToggles = LinkedHashMap<PlannerViewMode, ToggleButton>()

    // ---- bottom: status ----
    private val feedbackPill = Label("Planner").apply {
        styleClass.addAll("shell-status-pill", "shell-status-tone-muted")
    }
    private val feedbackLabel = Label("Ready when you are.").apply {
        styleClass += "shell-section-subtitle"
        isWrapText = true
    }
    private val countsLabel = Label(countsText(0, 0, 0, 0)).apply { styleClass += "diagnostics-metric-value" }
    private val updatedLabel = Label("Not loaded yet").apply { styleClass += "diagnostics-updated-label" }

    private var suppressToggle = false
    private lateinit var viewSwitcher: Node
    private lateinit var searchListener: ChangeListener<String>
    private lateinit var priorityFilterListener: ChangeListener<String>
    private lateinit var tagFilterListener: ChangeListener<String>
    private lateinit var viewToggleListener: ChangeListener<Toggle>

    init {
        styleClass.addAll("shell-route-scroll", "planner-scroll")
        isFitToWidth = true
        isFitToHeight = true
        hbarPolicy = ScrollBarPolicy.NEVER
        vbarPolicy = ScrollBarPolicy.NEVER

        viewSwitcher = buildViewSwitcher()

        taskListView.cellFactory = Callback { PlannerTaskCell(dueFormatter, zone) { LocalDate.now(clock) } }
        taskListView.contextMenu = buildContextMenu()
        taskListView.setOnKeyPressed(::onListKeyPressed)
        taskListView.setOnKeyTyped(::onListKeyTyped)
        taskListView.setOnMouseClicked { event ->
            if (event.clickCount == 2 && !taskListView.selectionModel.isEmpty) editSelected()
        }

        addButton.setOnAction { quickAdd() }
        refreshButton.setOnAction { refresh() }
        clearFiltersButton.setOnAction { clearFilters() }

        searchListener = ChangeListener<String> { _, _, _ -> applyFilter() }
        searchField.textProperty().addListener(searchListener)
        priorityFilterListener = ChangeListener<String> { _, _, _ -> applyFilter() }
        priorityFilterCombo.valueProperty().addListener(priorityFilterListener)
        tagFilterListener = ChangeListener<String> { _, _, _ -> applyFilter() }
        tagFilterCombo.valueProperty().addListener(tagFilterListener)

        content = buildRoot()
        applyFilter()
        installKeyboardShortcuts()
    }

    /**
     * Screen-local shortcuts (Ctrl/Cmd+N, Ctrl/Cmd+F) — scoped to this view rather than the
     * global [org.jarvis.desktop.shell.ShellRoot] accelerator table, since "new" / "find" are
     * meaningful only while Planner is the active route. An event FILTER (capturing phase) so
     * it fires no matter which child control currently holds focus.
     */
    private fun installKeyboardShortcuts() {
        addEventFilter(KeyEvent.KEY_PRESSED) { event ->
            if (!event.isShortcutDown) return@addEventFilter
            when (event.code) {
                KeyCode.N -> { titleField.requestFocus(); event.consume() }
                KeyCode.F -> { searchField.requestFocus(); event.consume() }
                else -> {}
            }
        }
    }

    // ---- lifecycle ----

    override fun onRouteActivated() {
        refresh()
    }

    override fun onShellShutdown() {
        dispose()
    }

    private fun dispose() {
        searchField.textProperty().removeListener(searchListener)
        priorityFilterCombo.valueProperty().removeListener(priorityFilterListener)
        tagFilterCombo.valueProperty().removeListener(tagFilterListener)
        viewGroup.selectedToggleProperty().removeListener(viewToggleListener)
        worker.shutdownNow()
    }

    // ---- layout ----

    private fun buildRoot(): BorderPane = BorderPane().apply {
        styleClass += "shell-planner-view"
        top = buildTop()
        center = taskListView
        bottom = buildBottom()
        BorderPane.setMargin(taskListView, Insets(0.0, 20.0, 0.0, 20.0))
    }

    private fun buildTop(): Node {
        val titleBlock = VBox(
            4.0,
            Label("Planner").apply { styleClass += "shell-page-title" },
            Label("Your tasks for today — search, filter and act without leaving the list.").apply {
                styleClass += "shell-page-subtitle"
                isWrapText = true
            }
        )
        val spacer = Region().also { HBox.setHgrow(it, Priority.ALWAYS) }
        val header = HBox(12.0, titleBlock, spacer, refreshButton).apply { alignment = Pos.CENTER_LEFT }

        val quickAdd = FlowPane(10.0, 10.0).apply {
            styleClass += "planner-quick-add"
            children.addAll(titleField, priorityCombo, dueDatePicker, addButton)
        }
        val filters = FlowPane(10.0, 10.0).apply {
            styleClass += "planner-filter-row"
            children.addAll(searchField, priorityFilterCombo, tagFilterCombo, clearFiltersButton)
        }
        return VBox(12.0, header, quickAdd, viewSwitcher, filters).apply {
            styleClass += "planner-top"
            padding = Insets(20.0, 20.0, 12.0, 20.0)
        }
    }

    private fun buildBottom(): Node {
        val spacer = Region().also { HBox.setHgrow(it, Priority.ALWAYS) }
        return HBox(12.0, feedbackPill, feedbackLabel, spacer, countsLabel, updatedLabel).apply {
            styleClass += "planner-status-bar"
            alignment = Pos.CENTER_LEFT
            padding = Insets(10.0, 20.0, 14.0, 20.0)
        }
    }

    private fun buildViewSwitcher(): Node {
        val box = HBox(4.0).apply {
            styleClass += "planner-view-switcher"
            alignment = Pos.CENTER_LEFT
        }
        PlannerViewMode.values().forEach { mode ->
            val toggle = ToggleButton(mode.label).apply {
                styleClass += "planner-view-toggle"
                userData = mode
                toggleGroup = viewGroup
                isSelected = mode == currentView
            }
            viewToggles[mode] = toggle
            box.children += toggle
        }
        viewToggleListener = ChangeListener<Toggle> { _, _, selected ->
            if (!suppressToggle) {
                val mode = selected?.userData as? PlannerViewMode
                if (mode == null) {
                    // Keep exactly one lens selected — re-select the current one.
                    suppressToggle = true
                    viewGroup.selectToggle(viewToggles[currentView])
                    suppressToggle = false
                } else {
                    currentView = mode
                    applyFilter()
                }
            }
        }
        viewGroup.selectedToggleProperty().addListener(viewToggleListener)
        return box
    }

    // ---- data / filtering ----

    private fun refresh() {
        if (!refreshInFlight.compareAndSet(false, true)) return
        setFeedback("Loading", "shell-status-tone-info", "Loading planner tasks…")
        worker.execute {
            try {
                val snapshot = readModel.loadSnapshot()
                Platform.runLater {
                    allTasks = snapshot.tasks
                    refreshTagFilterOptions()
                    applyFilter()
                    setFeedback("Ready", "shell-status-tone-success", "Loaded ${snapshot.totalCount} task(s).")
                    markUpdated()
                }
            } catch (e: Exception) {
                Platform.runLater {
                    setFeedback("Error", "shell-status-tone-error", e.message ?: "Planner load failed.")
                    updatedLabel.text = "Planner load failed"
                }
            } finally {
                refreshInFlight.set(false)
            }
        }
    }

    /** Recompute the visible list from [allTasks] and the current UI selections, preserving selection. */
    internal fun applyFilter() {
        val filtered = PlannerFilter.apply(
            tasks = allTasks,
            view = currentView,
            query = searchField.text.orEmpty(),
            priorityFilter = priorityFilterValue(),
            tagFilter = tagFilterValue(),
            today = LocalDate.now(clock),
            zone = zone,
        )
        val previouslySelected = taskListView.selectionModel.selectedItem?.id
        items.setAll(filtered)
        restoreSelection(previouslySelected)
        updateCounts()
    }

    private fun restoreSelection(id: Long?) {
        if (id == null) return
        val index = items.indexOfFirst { it.id == id }
        if (index >= 0) {
            taskListView.selectionModel.select(index)
            taskListView.scrollTo(index)
        } else {
            taskListView.selectionModel.clearSelection()
        }
    }

    /** Ensure the task with [id] is visible and selected, relaxing the view/filters if needed. */
    private fun revealTask(id: Long) {
        if (items.none { it.id == id }) {
            clearFilters()
            selectView(PlannerViewMode.ALL)
        }
        val index = items.indexOfFirst { it.id == id }
        if (index >= 0) {
            taskListView.selectionModel.select(index)
            taskListView.scrollTo(index)
            taskListView.requestFocus()
        }
    }

    internal fun selectView(mode: PlannerViewMode) {
        currentView = mode
        val toggle = viewToggles[mode]
        if (toggle != null && viewGroup.selectedToggle !== toggle) {
            suppressToggle = true
            viewGroup.selectToggle(toggle)
            suppressToggle = false
        }
        applyFilter()
    }

    /**
     * Test/render seam: install [tasks] as the snapshot and show [view] synchronously on the
     * FX thread (no worker, no network). Used by the offscreen snapshot renderer and item-level
     * tests that want a deterministic list without standing up a mock backend.
     */
    internal fun renderWith(tasks: List<TodoTask>, view: PlannerViewMode = currentView) {
        allTasks = tasks
        refreshTagFilterOptions()
        selectView(view)
        val total = tasks.size
        val done = tasks.count { it.status == "DONE" }
        val open = tasks.count { PlannerFilter.isOpen(it) }
        setFeedback("Ready", "shell-status-tone-success", "Loaded $total task(s).")
        countsLabel.text = countsText(total, open, done, items.size)
        // Keep the "last updated" footer consistent with the "Loaded N tasks" feedback (the real
        // refresh path does this too) so the header never reads "Not loaded yet" after a render.
        markUpdated()
    }

    private fun clearFilters() {
        searchField.clear()
        priorityFilterCombo.value = ANY_PRIORITY
        tagFilterCombo.value = ANY_TAG
    }

    private fun refreshTagFilterOptions() {
        val current = tagFilterCombo.value
        val tags = allTasks.asSequence()
            .flatMap { it.tags.asSequence() }
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .sorted()
            .toList()
        val options = buildList {
            add(ANY_TAG)
            addAll(tags)
        }
        if (tagFilterCombo.items.toList() != options) {
            tagFilterCombo.items.setAll(options)
        }
        tagFilterCombo.value = if (current != null && current in options) current else ANY_TAG
    }

    private fun updateCounts() {
        val total = allTasks.size
        val done = allTasks.count { it.status == "DONE" }
        val open = allTasks.count { PlannerFilter.isOpen(it) }
        countsLabel.text = countsText(total, open, done, items.size)
    }

    private fun priorityFilterValue(): String? = priorityFilterCombo.value?.takeIf { it != ANY_PRIORITY }

    private fun tagFilterValue(): String? = tagFilterCombo.value?.takeIf { it != ANY_TAG }

    // ---- interactions ----

    private fun quickAdd() {
        val title = titleField.text?.trim().orEmpty()
        if (title.isBlank()) {
            setFeedback("Input needed", "shell-status-tone-warning", "Task title is required to add a task.")
            titleField.requestFocus()
            return
        }
        if (!actionInFlight.compareAndSet(false, true)) return
        setFeedback("Working", "shell-status-tone-info", "Creating task…")
        val priority = priorityCombo.value ?: DEFAULT_PRIORITY
        val due = dueDatePicker.value?.toDueInstant()
        worker.execute {
            try {
                val created = readModel.createTodo(title, null, priority, due)
                val snapshot = readModel.loadSnapshot()
                Platform.runLater {
                    titleField.clear()
                    dueDatePicker.value = null
                    priorityCombo.value = DEFAULT_PRIORITY
                    allTasks = snapshot.tasks
                    refreshTagFilterOptions()
                    applyFilter()
                    revealTask(created.id)
                    setFeedback("Ready", "shell-status-tone-success", "Task created.")
                    markUpdated()
                }
            } catch (e: Exception) {
                Platform.runLater {
                    setFeedback("Error", "shell-status-tone-error", e.message ?: "Task creation failed.")
                }
            } finally {
                actionInFlight.set(false)
            }
        }
    }

    internal fun completeSelected() {
        val task = taskListView.selectionModel.selectedItem ?: return
        if (!PlannerFilter.isOpen(task)) return
        runAction("Completing task…", "Task completed.", "Complete failed.") { readModel.completeTodo(task.id) }
    }

    /**
     * Best-effort reopen. The backend exposes no status-change endpoint (todo/update
     * merges title/description/priority/due only), so this attempts an update and then
     * honestly reports whether the task actually left DONE — it never fakes success.
     */
    private fun reopenSelected() {
        val task = taskListView.selectionModel.selectedItem ?: return
        if (task.status != "DONE") return
        if (!actionInFlight.compareAndSet(false, true)) return
        setFeedback("Working", "shell-status-tone-info", "Attempting to reopen…")
        worker.execute {
            try {
                readModel.updateTodo(task.id, task.title, null, task.priority, task.dueDate)
                val snapshot = readModel.loadSnapshot()
                val reopened = snapshot.tasks.firstOrNull { it.id == task.id }
                val stillDone = reopened == null || reopened.status == "DONE"
                Platform.runLater {
                    allTasks = snapshot.tasks
                    refreshTagFilterOptions()
                    applyFilter()
                    if (stillDone) {
                        setFeedback(
                            "Not supported",
                            "shell-status-tone-warning",
                            "Reopen isn't supported by the backend (no status-change endpoint), so the task stays DONE."
                        )
                    } else {
                        setFeedback("Ready", "shell-status-tone-success", "Task reopened.")
                    }
                    markUpdated()
                }
            } catch (e: Exception) {
                Platform.runLater {
                    setFeedback("Error", "shell-status-tone-error", e.message ?: "Reopen failed.")
                }
            } finally {
                actionInFlight.set(false)
            }
        }
    }

    private fun editSelected() {
        val task = taskListView.selectionModel.selectedItem ?: return
        val titleInput = TextField(task.title).apply { promptText = "Task title" }
        val descriptionInput = TextField(task.description.orEmpty()).apply { promptText = "Optional description" }
        val priorityInput = ComboBox<String>().apply {
            items.addAll(PRIORITIES)
            value = task.priority.takeIf { it in PRIORITIES } ?: DEFAULT_PRIORITY
        }
        val dueInput = DatePicker(task.dueDate?.atZone(zone)?.toLocalDate())
        val form = VBox(
            10.0,
            Label("Title"), titleInput,
            Label("Description"), descriptionInput,
            Label("Priority"), priorityInput,
            Label("Due date"), dueInput,
        )
        val dialog = ScrollableDialog.build(
            title = "Edit task",
            header = "Edit \"${task.title}\"",
            bodyNode = form,
            confirmLabel = "Save",
            owner = scene?.window,
            validator = { if (titleInput.text.isNullOrBlank()) titleInput else null },
        )
        if (dialog.showAndWaitConfirmed()) {
            submitUpdate(
                task.id,
                titleInput.text.trim(),
                descriptionInput.text,
                priorityInput.value ?: task.priority,
                dueInput.value?.toDueInstant(),
                "Task updated.",
            )
        }
    }

    private fun rescheduleSelected() {
        val task = taskListView.selectionModel.selectedItem ?: return
        val picker = DatePicker(task.dueDate?.atZone(zone)?.toLocalDate() ?: LocalDate.now(clock))
        val form = VBox(8.0, Label("Pick a new due date"), picker)
        val dialog = ScrollableDialog.build(
            title = "Reschedule task",
            header = "Reschedule \"${task.title}\"",
            bodyNode = form,
            confirmLabel = "Reschedule",
            owner = scene?.window,
            validator = { if (picker.value == null) picker else null },
        )
        if (dialog.showAndWaitConfirmed()) {
            picker.value?.let { picked ->
                submitUpdate(task.id, task.title, null, task.priority, picked.toDueInstant(), "Rescheduled to $picked.")
            }
        }
    }

    private fun deferSelected() {
        val task = taskListView.selectionModel.selectedItem ?: return
        val base = task.dueDate?.atZone(zone)?.toLocalDate() ?: LocalDate.now(clock)
        val next = base.plusDays(1)
        submitUpdate(task.id, task.title, null, task.priority, next.toDueInstant(), "Deferred to $next.")
    }

    private fun changePriority(priority: String) {
        val task = taskListView.selectionModel.selectedItem ?: return
        if (task.priority == priority) return
        submitUpdate(task.id, task.title, null, priority, null, "Priority set to $priority.")
    }

    private fun deleteSelected() {
        val task = taskListView.selectionModel.selectedItem ?: return
        val confirmed = ScrollableDialog.confirm(
            title = "Delete task",
            body = "Delete \"${task.title}\"? This permanently removes the task and cannot be undone.",
            confirmLabel = "Delete",
            destructive = true,
            owner = scene?.window,
        )
        if (confirmed) {
            runAction("Deleting task…", "Task deleted.", "Delete failed.") { readModel.deleteTodo(task.id) }
        }
    }

    private fun skipSelectedOccurrence() {
        val task = taskListView.selectionModel.selectedItem ?: return
        runAction("Skipping occurrence…", "Occurrence skipped.", "Skip failed.") { readModel.skipOccurrence(task.id) }
    }

    private fun completeSelectedOccurrence() {
        val task = taskListView.selectionModel.selectedItem ?: return
        runAction("Completing occurrence…", "Occurrence completed.", "Complete-occurrence failed.") {
            readModel.completeOccurrence(task.id)
        }
    }

    private fun generateSelectedOccurrences() {
        val task = taskListView.selectionModel.selectedItem ?: return
        runAction("Generating occurrences…", "Generated next occurrences.", "Generate failed.") {
            readModel.generateNextOccurrences(task.id, PlannerReadModel.DEFAULT_GENERATE_OCCURRENCE_COUNT)
        }
    }

    private fun submitUpdate(
        id: Long,
        title: String,
        description: String?,
        priority: String,
        dueDate: Instant?,
        success: String,
    ) {
        runAction("Updating task…", success, "Update failed.") {
            readModel.updateTodo(id, title, description, priority, dueDate)
        }
    }

    /** Run a blocking mutation off-thread, reload the snapshot, then re-render — single-flight. */
    private fun runAction(progress: String, success: String, failure: String, block: () -> Unit) {
        if (!actionInFlight.compareAndSet(false, true)) return
        setFeedback("Working", "shell-status-tone-info", progress)
        worker.execute {
            try {
                block()
                val snapshot = readModel.loadSnapshot()
                Platform.runLater {
                    allTasks = snapshot.tasks
                    refreshTagFilterOptions()
                    applyFilter()
                    setFeedback("Ready", "shell-status-tone-success", success)
                    markUpdated()
                }
            } catch (e: Exception) {
                Platform.runLater {
                    setFeedback("Error", "shell-status-tone-error", e.message ?: failure)
                }
            } finally {
                actionInFlight.set(false)
            }
        }
    }

    // ---- keyboard + context menu ----

    private fun onListKeyPressed(event: KeyEvent) {
        when (event.code) {
            KeyCode.ENTER -> { editSelected(); event.consume() }
            KeyCode.SPACE -> { completeSelected(); event.consume() }
            KeyCode.DELETE -> { deleteSelected(); event.consume() }
            else -> {}
        }
    }

    private fun onListKeyTyped(event: KeyEvent) {
        val typed = event.character
        if (typed.isEmpty()) return
        val first = typed[0]
        if (!first.isLetterOrDigit()) return
        if (searchField.isFocused) return
        searchField.requestFocus()
        searchField.text = (searchField.text ?: "") + typed
        searchField.positionCaret(searchField.text.length)
        event.consume()
    }

    private fun buildContextMenu(): ContextMenu {
        val menu = ContextMenu()
        menu.setOnShowing { populateContextMenu(menu) }
        return menu
    }

    private fun populateContextMenu(menu: ContextMenu) {
        menu.items.clear()
        val task = taskListView.selectionModel.selectedItem
        if (task == null) {
            menu.items += MenuItem("No task selected").apply { isDisable = true }
            return
        }
        menu.items += menuItem("Edit…") { editSelected() }
        when {
            PlannerFilter.isOpen(task) && task.isRecurringOccurrence -> {
                menu.items += menuItem("Complete occurrence") { completeSelectedOccurrence() }
                menu.items += menuItem("Skip occurrence") { skipSelectedOccurrence() }
            }
            PlannerFilter.isOpen(task) -> menu.items += menuItem("Complete") { completeSelected() }
            task.status == "DONE" -> menu.items += menuItem("Reopen") { reopenSelected() }
        }
        if (task.isRecurringTemplate) {
            menu.items += menuItem("Generate next occurrences") { generateSelectedOccurrences() }
        }
        menu.items += SeparatorMenuItem()
        menu.items += menuItem("Reschedule…") { rescheduleSelected() }
        menu.items += menuItem("Defer 1 day") { deferSelected() }
        menu.items += Menu("Priority").apply {
            PRIORITIES.forEach { priority -> items += menuItem(priority) { changePriority(priority) } }
        }
        menu.items += SeparatorMenuItem()
        menu.items += menuItem("Delete") { deleteSelected() }
    }

    private fun menuItem(text: String, action: () -> Unit): MenuItem =
        MenuItem(text).apply { setOnAction { action() } }

    // ---- small helpers ----

    private fun markUpdated() {
        updatedLabel.text = "Updated ${updatedFormatter.format(Instant.now(clock))}"
    }

    private fun setFeedback(pill: String, tone: String, message: String) {
        feedbackPill.text = pill
        applyTone(feedbackPill, tone)
        feedbackLabel.text = message
        // Loading -> Ready/Error is a background-triggered status change (worker thread callback,
        // not a focus-carrying UI event) — nudge AT so it is re-announced (WCAG 4.1.3).
        ShellPanelSupport.announce(feedbackPill)
        ShellPanelSupport.announce(feedbackLabel)
    }

    private fun applyTone(label: Label, tone: String) {
        label.styleClass.removeAll(TONE_CLASSES)
        if (tone !in label.styleClass) label.styleClass += tone
    }

    private fun LocalDate.toDueInstant(): Instant = atStartOfDay(zone).toInstant()

    private companion object {
        private const val ANY_PRIORITY = "Any priority"
        private const val ANY_TAG = "Any tag"
        private const val DEFAULT_PRIORITY = "MEDIUM"
        private val PRIORITIES = listOf("LOW", "MEDIUM", "HIGH", "URGENT")
        private val TONE_CLASSES = listOf(
            "shell-status-tone-muted",
            "shell-status-tone-info",
            "shell-status-tone-success",
            "shell-status-tone-warning",
            "shell-status-tone-error",
        )

        private fun countsText(total: Int, open: Int, done: Int, showing: Int): String =
            "Total $total   ·   Open $open   ·   Done $done   ·   Showing $showing"
    }
}
