package org.bitfennec.lime.keyboard.container

import org.bitfennec.lime.database.entity.Clipboard
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unit test validating container scroll-to-top reset policy and state transitions.
 */
class ContainerScrollResetTest {

    @Test
    fun testCandidateExpansionResetScrollPolicy() {
        // 1. Initial / re-open state: freshly opened container must trigger reset even if composition text is unchanged
        val shouldResetOnOpen = CandidatesContainer.shouldResetCandidateScroll(
            pendingScrollToTopOnOpen = true,
            currentFirstText = "测试",
            lastFirstText = "测试"
        )
        assertTrue("Freshly opened candidate container must reset scroll to top", shouldResetOnOpen)

        // 2. Pagination scenario: container remains open, user scrolls, page 2 appended with same first candidate
        val shouldResetOnPagination = CandidatesContainer.shouldResetCandidateScroll(
            pendingScrollToTopOnOpen = false,
            currentFirstText = "测试",
            lastFirstText = "测试"
        )
        assertFalse("Pagination in an open container must NOT reset scroll to top", shouldResetOnPagination)

        // 3. New composition scenario: user types new character changing top candidate
        val shouldResetOnTextChange = CandidatesContainer.shouldResetCandidateScroll(
            pendingScrollToTopOnOpen = false,
            currentFirstText = "测定",
            lastFirstText = "测试"
        )
        assertTrue("New composition must reset scroll to top", shouldResetOnTextChange)

        // 4. First candidate remains null / empty list
        val shouldResetNull = CandidatesContainer.shouldResetCandidateScroll(
            pendingScrollToTopOnOpen = false,
            currentFirstText = null,
            lastFirstText = null
        )
        assertFalse("Unchanged null candidates must not reset scroll", shouldResetNull)
    }

    @Test
    fun testClipboardResetScrollPolicy() {
        val oldItem = Clipboard(content = "old", time = 100L, isKeep = 0)
        val newItem = Clipboard(content = "new", time = 200L, isKeep = 0)
        val pinnedItem = Clipboard(content = "pinned", time = 50L, isKeep = 1)

        assertTrue(
            ClipBoardContainer.shouldResetClipboardScroll(
                pendingScrollToTopOnOpen = true,
                pendingPinnedItemMatched = false,
                wasAtTop = false,
                previousList = listOf(oldItem),
                newList = listOf(newItem, oldItem),
            )
        )

        assertTrue(
            ClipBoardContainer.shouldResetClipboardScroll(
                pendingScrollToTopOnOpen = false,
                pendingPinnedItemMatched = true,
                wasAtTop = false,
                previousList = listOf(oldItem),
                newList = listOf(pinnedItem, oldItem),
            )
        )

        assertTrue(
            ClipBoardContainer.shouldResetClipboardScroll(
                pendingScrollToTopOnOpen = false,
                pendingPinnedItemMatched = false,
                wasAtTop = true,
                previousList = listOf(oldItem),
                newList = listOf(newItem, oldItem),
            )
        )

        assertTrue(
            ClipBoardContainer.shouldResetClipboardScroll(
                pendingScrollToTopOnOpen = false,
                pendingPinnedItemMatched = false,
                wasAtTop = true,
                previousList = listOf(pinnedItem, oldItem),
                newList = listOf(pinnedItem, newItem, oldItem),
            )
        )

        assertFalse(
            ClipBoardContainer.shouldResetClipboardScroll(
                pendingScrollToTopOnOpen = false,
                pendingPinnedItemMatched = false,
                wasAtTop = false,
                previousList = listOf(oldItem),
                newList = listOf(newItem, oldItem),
            )
        )

        assertFalse(
            ClipBoardContainer.shouldResetClipboardScroll(
                pendingScrollToTopOnOpen = false,
                pendingPinnedItemMatched = false,
                wasAtTop = true,
                previousList = listOf(oldItem),
                newList = emptyList(),
            )
        )
    }
}
