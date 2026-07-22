package org.jarvis.desktop.features.brain

import javafx.application.Platform
import javafx.geometry.Insets
import javafx.geometry.Pos
import javafx.scene.Node
import javafx.scene.control.Button
import javafx.scene.control.Label
import javafx.scene.control.ScrollPane
import javafx.scene.control.TextArea
import javafx.scene.layout.BorderPane
import javafx.scene.layout.HBox
import javafx.scene.layout.Priority
import javafx.scene.layout.Region
import javafx.scene.layout.StackPane
import javafx.scene.layout.VBox
import org.jarvis.desktop.api.ApiClient
import org.jarvis.desktop.components.ChatScrollController
import org.jarvis.desktop.features.common.ShellPanelSupport
import org.jarvis.desktop.shell.ShellRouteContent
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Brain / AI chat panel — lets the operator talk to the 14B brain directly
 * through `POST /api/v1/llm/chat`. Conversation history is kept in-memory and
 * rendered immutably (a new bubble is built on each turn).
 *
 * ## Layout
 * The view is a stable three-region [BorderPane] so the chat never loses its
 * anchors as content grows:
 * - **top** — a fixed conversation header that never scrolls;
 * - **center** — the scrollable [messageScrollPane]; long messages wrap and
 *   fenced code blocks scroll horizontally *inside their own* [TextArea] rather
 *   than pushing the page wide;
 * - **bottom** — a fixed composer (input + Send/Clear) that never leaves the
 *   viewport, at 1024x768 and at 200% scale alike.
 *
 * The outer type stays a [ScrollPane] because the shell renders a route as-is
 * only when it already manages its own scrolling (otherwise it double-wraps it
 * in a scroller, which would let the composer scroll away). Configured with
 * `fitToHeight`, the outer pane is a non-scrolling sizing shell that pins the
 * [BorderPane] to the viewport; all real scrolling happens in [messageScrollPane].
 *
 * Auto-follow / jump-to-latest behaviour lives in [ChatScrollController].
 */
class BrainChatView(
    apiClient: ApiClient
) : ScrollPane(), ShellRouteContent {
    private val readModel = BrainChatReadModel(apiClient)
    private val worker = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "jarvis-desktop-app-brain").apply { isDaemon = true }
    }
    private val sendInFlight = AtomicBoolean(false)
    private val disposed = AtomicBoolean(false)

    private val statusPill = ShellPanelSupport.statusPill("Brain")
    private val statusLabel = ShellPanelSupport.sectionSubtitle(
        "Direct line to the local Qwen3-14B brain via /api/v1/llm/chat. Ask anything; replies run on the on-device GPU."
    )

    private val transcript = VBox(12.0).apply {
        styleClass += "brain-transcript"
        padding = Insets(4.0, 24.0, 16.0, 24.0)
    }

    /** The scrollable message history. Exposed so tests can prove the composer is not inside it. */
    val messageScrollPane: ScrollPane = ScrollPane(transcript).apply {
        styleClass += "shell-content-scroll"
        isFitToWidth = true
        hbarPolicy = ScrollBarPolicy.NEVER
        vbarPolicy = ScrollBarPolicy.AS_NEEDED
    }

    private val scrollController = ChatScrollController(messageScrollPane)

    private val promptField = TextArea().apply {
        promptText = "Ask the brain… (Ctrl+Enter to send)"
        isWrapText = true
        prefRowCount = 3
    }
    private val sendButton = Button("Send").apply {
        styleClass += "shell-action-button"
        setOnAction { send() }
    }
    private val clearButton = Button("Clear").apply {
        styleClass += "shell-action-button-danger"
        setOnAction { clearTranscript() }
    }
    private val jumpButton = Button("Jump to latest").apply {
        styleClass += "shell-action-button"
        styleClass += "shell-action-button-primary"
        isFocusTraversable = false
        setOnAction { scrollController.jumpToLatest() }
    }

    init {
        styleClass += "shell-route-scroll"
        styleClass += "shell-brain-view"
        // Non-scrolling sizing shell: pin content to the viewport so the inner
        // BorderPane owns the fixed header/composer and the scrolling center.
        isFitToWidth = true
        isFitToHeight = true
        isPannable = false
        hbarPolicy = ScrollBarPolicy.NEVER
        vbarPolicy = ScrollBarPolicy.NEVER
        content = buildRoot()
        promptField.setOnKeyPressed { event ->
            if (event.isControlDown && event.code.name == "ENTER") {
                send()
            }
        }
        renderEmpty()
    }

    override fun onShellShutdown() {
        disposed.set(true)
        scrollController.dispose()
        worker.shutdownNow()
    }

    private fun buildRoot(): Node {
        val header = VBox(8.0).apply {
            styleClass += "brain-chat-header"
            padding = Insets(20.0, 24.0, 16.0, 24.0)
            children += HBox(12.0).apply {
                alignment = Pos.CENTER_LEFT
                children += VBox(4.0).apply {
                    children += Label("Brain / AI Chat").apply { styleClass += "shell-page-title" }
                    children += Label("Converse with the 14B brain in natural language.").apply {
                        styleClass += "shell-page-subtitle"
                        isWrapText = true
                    }
                }
                val spacer = Region()
                HBox.setHgrow(spacer, Priority.ALWAYS)
                children += spacer
                children += statusPill
            }
            children += statusLabel
        }

        val jumpBar = HBox(jumpButton).apply {
            styleClass += "brain-jump-bar"
            alignment = Pos.BOTTOM_CENTER
            padding = Insets(0.0, 0.0, 18.0, 0.0)
            // Only the button itself intercepts clicks; the rest passes through to the scroll pane.
            isPickOnBounds = false
            visibleProperty().bind(scrollController.showJumpToLatest)
            managedProperty().bind(scrollController.showJumpToLatest)
        }

        val center = StackPane(messageScrollPane, jumpBar).apply {
            StackPane.setAlignment(jumpBar, Pos.BOTTOM_CENTER)
        }

        val composer = VBox(10.0).apply {
            styleClass += "brain-chat-composer"
            padding = Insets(12.0, 24.0, 20.0, 24.0)
            children += promptField
            children += HBox(12.0, sendButton, clearButton).apply { alignment = Pos.CENTER_LEFT }
        }

        return BorderPane().apply {
            styleClass += "shell-brain-view"
            top = header
            this.center = center
            bottom = composer
        }
    }

    private fun send() {
        val prompt = promptField.text?.trim().orEmpty()
        if (prompt.isBlank()) {
            statusPill.text = "Input needed"
            ShellPanelSupport.applyTone(statusPill, "shell-status-tone-warning")
            statusLabel.text = "Type a message before sending."
            return
        }
        if (!sendInFlight.compareAndSet(false, true)) {
            return
        }

        appendBubble("You", prompt, isUser = true)
        promptField.clear()
        sendButton.isDisable = true
        statusPill.text = "Thinking"
        ShellPanelSupport.applyTone(statusPill, "shell-status-tone-info")
        statusLabel.text = "The 14B brain is generating a reply…"

        worker.execute {
            try {
                val reply = readModel.chat(prompt)
                runOnFxIfLive {
                    appendBubble(reply.model ?: "Brain", reply.message, isUser = false)
                    statusPill.text = "Ready"
                    ShellPanelSupport.applyTone(statusPill, "shell-status-tone-success")
                    statusLabel.text = reply.model?.let { "Reply from $it." }
                        ?: "Reply received from the brain."
                }
            } catch (e: Exception) {
                runOnFxIfLive {
                    statusPill.text = "Error"
                    ShellPanelSupport.applyTone(statusPill, "shell-status-tone-error")
                    statusLabel.text = e.message ?: "Brain chat request failed."
                    appendBubble(
                        "Brain",
                        "Не удалось получить ответ. ${e.message ?: "Unknown error"}",
                        isUser = false
                    )
                }
            } finally {
                sendInFlight.set(false)
                runOnFxIfLive { sendButton.isDisable = false }
            }
        }
    }

    /** Run [block] on the FX thread, but drop it if the view was disposed (stale-callback guard). */
    private fun runOnFxIfLive(block: () -> Unit) {
        if (disposed.get()) return
        Platform.runLater { if (!disposed.get()) block() }
    }

    private fun appendBubble(speaker: String, text: String, isUser: Boolean) {
        if (transcript.children.size == 1 && transcript.children[0].styleClass.contains("shell-placeholder")) {
            transcript.children.clear()
        }
        val bubble = VBox(4.0).apply {
            styleClass += "shell-section-card"
            styleClass += if (isUser) "brain-bubble-user" else "brain-bubble-assistant"
            children += Label(speaker).apply {
                styleClass += if (isUser) "shell-status-tone-info" else "shell-status-tone-success"
                styleClass += "shell-section-title"
            }
            children += renderMessageBody(text)
        }
        transcript.children += bubble
        // Let the controller decide whether to follow to the bottom or offer a jump.
        scrollController.onContentAppended()
    }

    /**
     * Render a message body into design-system nodes. Plain prose wraps in a
     * [Label]; fenced ``` code blocks become a read-only, non-wrapping [TextArea]
     * that scrolls horizontally *within its own node* — never widening the page.
     */
    private fun renderMessageBody(text: String): List<Node> =
        splitCodeSegments(text).map { segment ->
            if (segment.isCode) codeNode(segment.text) else textNode(segment.text)
        }

    private fun textNode(body: String): Node =
        Label(body).apply {
            styleClass += "shell-section-subtitle"
            isWrapText = true
            maxWidth = Double.MAX_VALUE
        }

    private fun codeNode(code: String): Node =
        TextArea(code).apply {
            styleClass += "ai-code-label"
            isEditable = false
            isWrapText = false
            isFocusTraversable = false
            prefRowCount = (code.count { it == '\n' } + 1).coerceIn(1, MAX_CODE_ROWS)
            maxWidth = Double.MAX_VALUE
        }

    private data class BodySegment(val text: String, val isCode: Boolean)

    private fun splitCodeSegments(text: String): List<BodySegment> {
        if (!text.contains(CODE_FENCE)) return listOf(BodySegment(text, isCode = false))
        val segments = mutableListOf<BodySegment>()
        val buffer = StringBuilder()
        var inCode = false
        fun flush(isCode: Boolean) {
            val chunk = buffer.toString().trim('\n')
            if (chunk.isNotEmpty()) segments += BodySegment(chunk, isCode)
            buffer.setLength(0)
        }
        for (line in text.split("\n")) {
            if (line.trimStart().startsWith(CODE_FENCE)) {
                flush(inCode)
                inCode = !inCode
            } else {
                if (buffer.isNotEmpty()) buffer.append('\n')
                buffer.append(line)
            }
        }
        flush(inCode)
        return segments.ifEmpty { listOf(BodySegment(text, isCode = false)) }
    }

    private fun clearTranscript() {
        renderEmpty()
        statusPill.text = "Brain"
        ShellPanelSupport.applyTone(statusPill, "shell-status-tone-muted")
        statusLabel.text = "Conversation cleared."
    }

    private fun renderEmpty() {
        transcript.children.setAll(
            VBox(6.0).apply {
                styleClass.addAll("shell-section-card", "shell-placeholder")
                children += Label("Начни разговор — задай вопрос своему ассистенту.").apply {
                    styleClass += "shell-placeholder-body"
                    isWrapText = true
                }
            }
        )
    }

    private companion object {
        const val MAX_CODE_ROWS = 20
        const val CODE_FENCE = "```"
    }
}
