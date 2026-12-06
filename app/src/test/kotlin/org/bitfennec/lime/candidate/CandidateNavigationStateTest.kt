package org.bitfennec.lime.candidate

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CandidateNavigationStateTest {

    @Test
    fun firstHighlightStepMovesFromZeroToOne() {
        val nav = CandidateNavigationState(pageSize = 9)
        nav.sync(sessionId = 1L, candidateRevision = 10L, candidateCount = 5, hasNextPage = false)
        assertEquals(0, nav.selectedIndex)

        val step = nav.stepHighlight(delta = 1, candidateCount = 5, hasNextPage = false)
        assertTrue(step.changed)
        assertEquals(1, nav.selectedIndex)
        assertEquals(1, step.scrollToIndex)
    }

    @Test
    fun stepPageUpdatesPageStartAndPendingPageJumpAppliesOnContinuationSync() {
        val nav = CandidateNavigationState(pageSize = 9)
        nav.sync(sessionId = 1L, candidateRevision = 10L, candidateCount = 9, hasNextPage = true)

        val pendingStep = nav.stepPage(deltaPages = 1, candidateCount = 9, hasNextPage = true)
        assertFalse(pendingStep.changed)
        assertTrue(pendingStep.requestMore)
        assertEquals(0, nav.pageStartIndex)
        assertEquals(0, nav.selectedIndex)

        val continued = nav.sync(sessionId = 1L, candidateRevision = 10L, candidateCount = 18, hasNextPage = false)
        assertTrue(continued.isContinuation)
        assertEquals(9, nav.pageStartIndex)
        assertEquals(9, nav.selectedIndex)
        assertEquals(9, continued.scrollToIndex)

        val back = nav.stepPage(deltaPages = -1, candidateCount = 18, hasNextPage = false)
        assertTrue(back.changed)
        assertEquals(0, nav.pageStartIndex)
        assertEquals(0, nav.selectedIndex)
        assertEquals(0, back.scrollToIndex)
    }

    @Test
    fun stepHighlightAtLoadedBoundaryAppliesPendingAdvanceWhenMoreArrive() {
        val nav = CandidateNavigationState(pageSize = 9)
        nav.sync(sessionId = 1L, candidateRevision = 10L, candidateCount = 2, hasNextPage = true)
        assertTrue(nav.stepHighlight(1, candidateCount = 2, hasNextPage = true).changed)
        assertEquals(1, nav.selectedIndex)

        val atEdge = nav.stepHighlight(1, candidateCount = 2, hasNextPage = true)
        assertFalse(atEdge.changed)
        assertTrue(atEdge.requestMore)

        val continued = nav.sync(sessionId = 1L, candidateRevision = 10L, candidateCount = 5, hasNextPage = false)
        assertTrue(continued.isContinuation)
        assertEquals(2, nav.selectedIndex)
        assertEquals(2, continued.scrollToIndex)
    }

    @Test
    fun newRevisionResetsSelectionPageAndPendingState() {
        val nav = CandidateNavigationState(pageSize = 9)
        nav.sync(sessionId = 1L, candidateRevision = 10L, candidateCount = 18, hasNextPage = false)
        nav.stepPage(1, candidateCount = 18, hasNextPage = false)
        assertEquals(9, nav.pageStartIndex)

        val resetSync = nav.sync(sessionId = 1L, candidateRevision = 11L, candidateCount = 18, hasNextPage = false)
        assertFalse(resetSync.isContinuation)
        assertEquals(0, nav.pageStartIndex)
        assertEquals(0, nav.selectedIndex)
        assertNull(nav.stepHighlight(-1, candidateCount = 18, hasNextPage = false).scrollToIndex)
    }
}
