package org.jarvis.desktop.components

import javafx.scene.control.Button
import okhttp3.mockwebserver.MockWebServer
import org.jarvis.desktop.e2e.E2eFx
import org.jarvis.desktop.features.brain.BrainChatView
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Behaviour tests for the chat auto-follow / jump-to-latest logic.
 *
 * The scroll-following DECISION logic ([ChatScrollLogic]) is pure, so tests 1-4
 * are plain unit tests with no JavaFX toolkit. Test 5 asserts the physical
 * layout invariant — the composer must not live inside the scrolling message
 * region — through the real [BrainChatView] scene graph via [E2eFx].
 */
class ChatScrollControllerTest {

    // ---- (1) user at bottom follows streaming content ----

    @Test
    fun `user at bottom follows streaming content to bottom`() {
        // Arrange: a user scroll that lands at the bottom arms auto-follow.
        val atBottom = ChatScrollLogic.onUserScroll(ChatFollowState(), atBottom = true)
        assertTrue(atBottom.followEnabled)

        // Act: a streaming chunk arrives.
        val decision = ChatScrollLogic.onContentAppended(atBottom)

        // Assert: the viewport follows to the bottom, no jump affordance.
        assertTrue(decision.scrollToBottom, "content while at bottom should pin to bottom")
        assertFalse(decision.state.showJumpToLatest)
    }

    // ---- (2) user reading old messages is NOT pulled down ----

    @Test
    fun `user reading older messages is not pulled down by new content`() {
        // Arrange: the user scrolled up, disabling auto-follow.
        val scrolledUp = ChatScrollLogic.onUserScroll(ChatFollowState(), atBottom = false)
        assertFalse(scrolledUp.followEnabled, "scrolling up must stop auto-follow")

        // Act: new content arrives while they read history.
        val decision = ChatScrollLogic.onContentAppended(scrolledUp)

        // Assert: the viewport is left where the user put it.
        assertFalse(decision.scrollToBottom, "reader must not be yanked to the bottom")
    }

    // ---- (3) jump-to-latest signal appears ----

    @Test
    fun `jump to latest signal appears when content arrives while scrolled up`() {
        val scrolledUp = ChatScrollLogic.onUserScroll(ChatFollowState(), atBottom = false)

        val decision = ChatScrollLogic.onContentAppended(scrolledUp)

        assertTrue(
            decision.state.showJumpToLatest,
            "new content while scrolled up should surface the jump-to-latest affordance"
        )
    }

    // ---- (4) jumpToLatest returns to bottom + re-enables follow ----

    @Test
    fun `jumpToLatest returns to bottom and re-enables follow`() {
        val decision = ChatScrollLogic.onJumpToLatest()

        assertTrue(decision.scrollToBottom, "jump should snap to the bottom")
        assertTrue(decision.state.followEnabled, "jump should re-arm auto-follow")
        assertFalse(decision.state.showJumpToLatest, "jump should clear its own affordance")
    }

    // ---- (5) composer is NOT a descendant of the message ScrollPane ----

    @Test
    fun `composer is not a descendant of the message scroll pane`() {
        val server = MockWebServer()
        server.start()
        try {
            val view = E2eFx.onFx { BrainChatView(E2eFx.apiClientFor(server)) }

            E2eFx.onFx {
                val send = E2eFx.findAll<Button>(view.content).first { it.text == "Send" }

                // The Send button lives in the fixed composer, so it must NOT be
                // reachable from within the scrolling message region.
                val underMessages = E2eFx.findAll<Button>(view.messageScrollPane)
                assertFalse(
                    underMessages.any { it === send },
                    "composer Send button must stay outside the scrolling message region"
                )

                // ...but it must still be part of the view as a whole.
                assertTrue(
                    E2eFx.allNodes(view.content).any { it === send },
                    "composer must remain part of the view"
                )
            }
        } finally {
            server.shutdown()
        }
    }

    // ---- supporting pure-logic coverage ----

    @Test
    fun `isNearBottom honours the threshold and treats an empty range as at-bottom`() {
        assertTrue(ChatScrollLogic.isNearBottom(1.0, 0.0, 1.0), "exact bottom is near-bottom")
        assertTrue(ChatScrollLogic.isNearBottom(0.96, 0.0, 1.0), "within 5% counts as near-bottom")
        assertFalse(ChatScrollLogic.isNearBottom(0.5, 0.0, 1.0), "mid-scroll is not near-bottom")
        assertTrue(ChatScrollLogic.isNearBottom(0.0, 0.0, 0.0), "no scroll range means the bottom is already shown")
    }

    @Test
    fun `anchor is preserved when older history is prepended`() {
        // Content grew from 1000 to 1500 (500px added above); viewport is 500.
        // A reader anchored at the very top (vvalue 0.0) should shift down by the
        // added 500px: prevPixels 0 + 500 over a new 1000px travel = vvalue 0.5.
        val adjusted = ChatScrollLogic.anchorVvalueAfterPrepend(
            previousVvalue = 0.0,
            previousContentHeight = 1000.0,
            newContentHeight = 1500.0,
            viewportHeight = 500.0
        )
        assertEquals(0.5, adjusted, 1e-9)
    }
}
