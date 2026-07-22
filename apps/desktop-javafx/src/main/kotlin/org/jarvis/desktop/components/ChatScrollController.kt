package org.jarvis.desktop.components

import javafx.application.Platform
import javafx.beans.property.ReadOnlyBooleanProperty
import javafx.beans.property.SimpleBooleanProperty
import javafx.beans.value.ChangeListener
import javafx.scene.control.ScrollPane
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Immutable follow / jump-to-latest state for a scrolling chat transcript.
 *
 * - [followEnabled] — new (streaming) content should auto-scroll to the bottom.
 * - [showJumpToLatest] — new content has arrived while the user is scrolled up,
 *   so a "Jump to latest" affordance should be offered.
 */
data class ChatFollowState(
    val followEnabled: Boolean = true,
    val showJumpToLatest: Boolean = false
)

/** Outcome of a content/scroll event: the next state plus whether to pin to bottom. */
data class ChatScrollDecision(
    val state: ChatFollowState,
    val scrollToBottom: Boolean
)

/**
 * Pure, side-effect-free chat auto-follow decisions.
 *
 * Deliberately free of any JavaFX toolkit dependency so the behaviour that
 * matters — "follow while at bottom, stop when the user scrolls up, surface a
 * jump affordance, snap back on demand" — is unit testable as plain functions.
 * [ChatScrollController] is the thin adapter that binds these to a live
 * [ScrollPane].
 */
object ChatScrollLogic {

    /** A scroll position within the top 5% of the remaining travel counts as "at bottom". */
    const val NEAR_BOTTOM_THRESHOLD: Double = 0.95

    private const val EPSILON: Double = 1e-6

    /**
     * True when [vvalue] sits within [threshold] of the bottom of the scroll
     * range. When there is effectively no scroll range the view is, by
     * definition, already showing the bottom.
     */
    fun isNearBottom(
        vvalue: Double,
        vmin: Double,
        vmax: Double,
        threshold: Double = NEAR_BOTTOM_THRESHOLD
    ): Boolean {
        val range = vmax - vmin
        if (range <= EPSILON) return true
        val normalized = ((vvalue - vmin) / range).coerceIn(0.0, 1.0)
        return normalized >= threshold
    }

    /**
     * Fold a *user-initiated* scroll into the state. Reaching the bottom
     * re-arms auto-follow and clears the jump affordance; scrolling up disarms
     * auto-follow so streaming content no longer yanks the viewport.
     */
    fun onUserScroll(state: ChatFollowState, atBottom: Boolean): ChatFollowState =
        if (atBottom) {
            ChatFollowState(followEnabled = true, showJumpToLatest = false)
        } else {
            state.copy(followEnabled = false)
        }

    /**
     * Fold newly appended / streamed content into the state. While following we
     * pin to the bottom; otherwise we leave the viewport alone and raise the
     * jump-to-latest signal so the user can opt back in.
     */
    fun onContentAppended(state: ChatFollowState): ChatScrollDecision =
        if (state.followEnabled) {
            ChatScrollDecision(state.copy(showJumpToLatest = false), scrollToBottom = true)
        } else {
            ChatScrollDecision(state.copy(showJumpToLatest = true), scrollToBottom = false)
        }

    /** The user asked to jump to the latest message: snap to bottom and re-arm follow. */
    fun onJumpToLatest(): ChatScrollDecision =
        ChatScrollDecision(
            ChatFollowState(followEnabled = true, showJumpToLatest = false),
            scrollToBottom = true
        )

    /**
     * When older history is prepended above the current view, the same message
     * must stay visually anchored. Given the geometry before the prepend and the
     * new content height after it, return the [ScrollPane] vvalue that keeps the
     * previously visible content in place (i.e. shifted down by exactly the
     * amount of content added above it). Pure, so it is unit testable.
     */
    fun anchorVvalueAfterPrepend(
        previousVvalue: Double,
        previousContentHeight: Double,
        newContentHeight: Double,
        viewportHeight: Double,
        vmin: Double = 0.0,
        vmax: Double = 1.0
    ): Double {
        val range = vmax - vmin
        val newScrollable = newContentHeight - viewportHeight
        if (range <= EPSILON || newScrollable <= EPSILON) return vmin
        val prevScrollable = previousContentHeight - viewportHeight
        val prevPixels =
            if (prevScrollable <= EPSILON) 0.0
            else ((previousVvalue - vmin) / range).coerceIn(0.0, 1.0) * prevScrollable
        val added = (newContentHeight - previousContentHeight).coerceAtLeast(0.0)
        val newPixels = (prevPixels + added).coerceIn(0.0, newScrollable)
        return (vmin + (newPixels / newScrollable) * range).coerceIn(vmin, vmax)
    }
}

/**
 * Binds [ChatScrollLogic] to a live message [ScrollPane].
 *
 * Responsibilities kept here (and ONLY here) are the impure ones:
 * - observing user scrolling and folding it through the pure logic;
 * - performing the actual programmatic scroll-to-bottom while guarding against
 *   mistaking that programmatic scroll for a user gesture;
 * - exposing an observable [showJumpToLatest] the view can bind a button to;
 * - marshalling every mutation onto the FX thread and dropping late callbacks
 *   after [dispose] (stale-callback guard for streaming updates).
 */
class ChatScrollController(
    private val scrollPane: ScrollPane
) {
    private val jumpProperty = SimpleBooleanProperty(false)

    /** Observable: true only when new content arrived while the user is scrolled up. */
    val showJumpToLatest: ReadOnlyBooleanProperty
        get() = jumpProperty

    private var state = ChatFollowState()

    /** >0 while we are driving the scroll bar ourselves; guards the user-scroll listener. */
    private var programmaticDepth = 0

    private val disposed = AtomicBoolean(false)

    private val vvalueListener = ChangeListener<Number> { _, _, _ ->
        if (programmaticDepth == 0 && !disposed.get()) {
            handleUserScroll()
        }
    }

    init {
        scrollPane.vvalueProperty().addListener(vvalueListener)
    }

    /**
     * Notify that a message / streaming chunk was appended. Safe to call from
     * any thread; a no-op once disposed.
     */
    fun onContentAppended() = runOnFx {
        val decision = ChatScrollLogic.onContentAppended(state)
        state = decision.state
        jumpProperty.set(state.showJumpToLatest)
        if (decision.scrollToBottom) scrollToBottomGuarded()
    }

    /** Snap to the latest message and re-enable follow (wired to the button). */
    fun jumpToLatest() = runOnFx {
        val decision = ChatScrollLogic.onJumpToLatest()
        state = decision.state
        jumpProperty.set(false)
        if (decision.scrollToBottom) scrollToBottomGuarded()
    }

    /**
     * Preserve the visible anchor after older history has been prepended above
     * the current content. Does not touch follow state and never jumps to the
     * bottom.
     */
    fun onHistoryPrepended(previousContentHeight: Double, previousVvalue: Double) = runOnFx {
        programmaticDepth++
        try {
            scrollPane.layout()
            val viewportHeight = scrollPane.viewportBounds?.height ?: return@runOnFx
            val newContentHeight = scrollPane.content?.boundsInLocal?.height ?: previousContentHeight
            scrollPane.vvalue = ChatScrollLogic.anchorVvalueAfterPrepend(
                previousVvalue = previousVvalue,
                previousContentHeight = previousContentHeight,
                newContentHeight = newContentHeight,
                viewportHeight = viewportHeight,
                vmin = scrollPane.vmin,
                vmax = scrollPane.vmax
            )
        } finally {
            programmaticDepth--
        }
    }

    /** Detach listeners and drop any late callbacks. Idempotent. */
    fun dispose() {
        if (!disposed.compareAndSet(false, true)) return
        scrollPane.vvalueProperty().removeListener(vvalueListener)
    }

    private fun handleUserScroll() {
        val atBottom =
            if (!isScrollable()) true
            else ChatScrollLogic.isNearBottom(scrollPane.vvalue, scrollPane.vmin, scrollPane.vmax)
        state = ChatScrollLogic.onUserScroll(state, atBottom)
        jumpProperty.set(state.showJumpToLatest)
    }

    /** vmax stays 1.0 even without overflow, so decide scrollability from geometry. */
    private fun isScrollable(): Boolean {
        val viewportHeight = scrollPane.viewportBounds?.height ?: return false
        val contentHeight = scrollPane.content?.boundsInLocal?.height ?: return false
        return contentHeight > viewportHeight + 1.0
    }

    private fun scrollToBottomGuarded() {
        pinToBottomOnce()
        // A node added this pulse may only report its height on the next one;
        // re-pin once more so streaming content stays glued to the bottom.
        Platform.runLater { if (!disposed.get()) pinToBottomOnce() }
    }

    private fun pinToBottomOnce() {
        programmaticDepth++
        try {
            scrollPane.layout()
            scrollPane.vvalue = scrollPane.vmax
        } finally {
            programmaticDepth--
        }
    }

    private fun runOnFx(block: () -> Unit) {
        if (disposed.get()) return
        if (Platform.isFxApplicationThread()) {
            if (!disposed.get()) block()
        } else {
            Platform.runLater { if (!disposed.get()) block() }
        }
    }
}
