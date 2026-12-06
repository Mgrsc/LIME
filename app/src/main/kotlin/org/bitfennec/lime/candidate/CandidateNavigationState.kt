package org.bitfennec.lime.candidate

import org.bitfennec.lime.inputmethod.PhysicalKeyboardController

class CandidateNavigationState(
    private val pageSize: Int = PhysicalKeyboardController.CANDIDATE_PAGE_SIZE,
) {
    data class SyncResult(
        val isContinuation: Boolean,
        val scrollToIndex: Int?,
    )

    data class StepResult(
        val changed: Boolean,
        val scrollToIndex: Int?,
        val requestMore: Boolean,
    )

    var selectedIndex: Int = 0
        private set

    var pageStartIndex: Int = 0
        private set

    private var pendingTargetIndex: Int? = null
    private var pendingTargetPageStart: Int? = null
    private var renderedSessionId: Long = -1L
    private var renderedCandidateRevision: Long = -1L
    private var renderedCandidateCount: Int = 0

    fun sync(
        sessionId: Long,
        candidateRevision: Long,
        candidateCount: Int,
        hasNextPage: Boolean,
    ): SyncResult {
        if (candidateCount <= 0) {
            reset(clearRendered = false)
            renderedSessionId = sessionId
            renderedCandidateRevision = candidateRevision
            renderedCandidateCount = 0
            return SyncResult(isContinuation = false, scrollToIndex = null)
        }

        val isContinuation = renderedCandidateCount > 0 &&
            sessionId == renderedSessionId &&
            candidateRevision == renderedCandidateRevision &&
            candidateCount >= renderedCandidateCount

        renderedSessionId = sessionId
        renderedCandidateRevision = candidateRevision
        renderedCandidateCount = candidateCount

        if (!isContinuation) {
            selectedIndex = 0
            pageStartIndex = 0
            pendingTargetIndex = null
            pendingTargetPageStart = null
            return SyncResult(isContinuation = false, scrollToIndex = 0)
        }

        val targetPage = pendingTargetPageStart
        if (targetPage != null && targetPage < candidateCount) {
            pageStartIndex = targetPage
            selectedIndex = targetPage
            pendingTargetPageStart = null
            pendingTargetIndex = null
            return SyncResult(isContinuation = true, scrollToIndex = pageStartIndex)
        }

        val targetIndex = pendingTargetIndex
        if (targetIndex != null && targetIndex < candidateCount) {
            selectedIndex = targetIndex
            pageStartIndex = (selectedIndex / pageSize) * pageSize
            pendingTargetPageStart = null
            pendingTargetIndex = null
            return SyncResult(isContinuation = true, scrollToIndex = selectedIndex)
        }

        if (!hasNextPage) {
            pendingTargetPageStart = null
            pendingTargetIndex = null
        }

        selectedIndex = selectedIndex.coerceIn(0, candidateCount - 1)
        pageStartIndex = (selectedIndex / pageSize) * pageSize
        return SyncResult(isContinuation = true, scrollToIndex = null)
    }

    fun stepHighlight(delta: Int, candidateCount: Int, hasNextPage: Boolean): StepResult {
        if (candidateCount <= 0 || delta == 0) {
            return StepResult(changed = false, scrollToIndex = null, requestMore = false)
        }
        if (delta > 0 && selectedIndex >= candidateCount - 1) {
            if (hasNextPage) {
                pendingTargetPageStart = null
                pendingTargetIndex = candidateCount
                return StepResult(changed = false, scrollToIndex = null, requestMore = true)
            }
            return StepResult(changed = false, scrollToIndex = null, requestMore = false)
        }
        val next = (selectedIndex + delta).coerceIn(0, candidateCount - 1)
        if (next == selectedIndex) {
            return StepResult(changed = false, scrollToIndex = null, requestMore = false)
        }
        selectedIndex = next
        pageStartIndex = (next / pageSize) * pageSize
        pendingTargetPageStart = null
        pendingTargetIndex = null
        val requestMore = delta > 0 && hasNextPage && (candidateCount - 1 - next <= pageSize)
        return StepResult(changed = true, scrollToIndex = selectedIndex, requestMore = requestMore)
    }

    fun stepPage(deltaPages: Int, candidateCount: Int, hasNextPage: Boolean): StepResult {
        if (candidateCount <= 0 || deltaPages == 0) {
            return StepResult(changed = false, scrollToIndex = null, requestMore = false)
        }
        val targetStart = (pageStartIndex + deltaPages * pageSize).coerceAtLeast(0)
        if (targetStart >= candidateCount) {
            if (deltaPages > 0 && hasNextPage) {
                pendingTargetPageStart = targetStart
                pendingTargetIndex = targetStart
                return StepResult(changed = false, scrollToIndex = null, requestMore = true)
            }
            return StepResult(changed = false, scrollToIndex = null, requestMore = false)
        }
        if (targetStart == pageStartIndex && selectedIndex == targetStart) {
            return StepResult(changed = false, scrollToIndex = null, requestMore = false)
        }
        pageStartIndex = targetStart
        selectedIndex = targetStart
        pendingTargetPageStart = null
        pendingTargetIndex = null
        val requestMore = deltaPages > 0 && hasNextPage && (candidateCount - targetStart <= pageSize * 2)
        return StepResult(changed = true, scrollToIndex = pageStartIndex, requestMore = requestMore)
    }

    fun reset(clearRendered: Boolean = false) {
        selectedIndex = 0
        pageStartIndex = 0
        pendingTargetIndex = null
        pendingTargetPageStart = null
        if (clearRendered) {
            renderedSessionId = -1L
            renderedCandidateRevision = -1L
            renderedCandidateCount = 0
        }
    }
}
