package org.bitfennec.lime.inputmethod

import android.view.KeyEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhysicalKeyboardControllerTest {

    private class FakeHost : PhysicalKeyboardController.Host {
        override var isChineseMode: Boolean = true
        override var isEnglishMode: Boolean = false
        override var isPasswordField: Boolean = false
        override var isNumberField: Boolean = false
        override var isEmailOrUriField: Boolean = false
        override var isSymbolPairEnabled: Boolean = false
        override var isVoiceModalActive: Boolean = false
        override var isTextEditMode: Boolean = false
        override var hasExternalCandidates: Boolean = false
        override var isComposingOrPending: Boolean = false
        override var isAssociating: Boolean = false
        override var highlightedCandidateIndex: Int = 0
        override var pageStartIndex: Int = 0

        val actions = mutableListOf<String>()
        val sentNormalEvents = mutableListOf<KeyEvent>()
        var resetTempCaseCount = 0

        override fun stepCandidateHighlight(delta: Int) {
            actions += "stepHighlight:$delta"
            highlightedCandidateIndex = (highlightedCandidateIndex + delta).coerceAtLeast(0)
        }

        override fun stepCandidatePage(deltaPages: Int) {
            actions += "stepPage:$deltaPages"
            pageStartIndex = (pageStartIndex + deltaPages * PhysicalKeyboardController.CANDIDATE_PAGE_SIZE).coerceAtLeast(0)
            highlightedCandidateIndex = pageStartIndex
        }

        override fun resetCandidateNavigation() {
            actions += "resetNavigation"
            highlightedCandidateIndex = 0
            pageStartIndex = 0
        }

        override fun onLanguageSwitched(commitPendingCandidateIndex: Int?) {
            actions += "switchLang:$commitPendingCandidateIndex"
            isChineseMode = !isChineseMode
            isEnglishMode = !isChineseMode
        }

        override fun sendNormalKey(event: KeyEvent) {
            sentNormalEvents += event
            actions += "normalKey"
            isComposingOrPending = true
            isAssociating = false
        }

        override fun sendDeleteKey() {
            actions += "deleteKey"
        }

        override fun sendSpaceKey(selectedIndex: Int, insertSpace: Boolean) {
            actions += "spaceKey:$selectedIndex:$insertSpace"
            isComposingOrPending = false
            isAssociating = false
        }

        override fun sendEnterKey() {
            actions += "enterKey"
            isComposingOrPending = false
        }

        override fun sendClearComposition() {
            actions += "clearComposition"
            isComposingOrPending = false
        }

        override fun dismissPredictions() {
            actions += "dismissPredictions"
            isAssociating = false
        }

        override fun resetTemporaryCharCase() {
            resetTempCaseCount++
        }

        override fun sendSelectCandidateByIndex(index: Int, fallbackKeyCode: Int) {
            actions += "selectByIndex:$index:$fallbackKeyCode"
            isComposingOrPending = false
            isAssociating = false
        }

        override fun sendCommitThenText(text: String, moveCursorLeft: Boolean) {
            actions += "commitThenText:$text:$moveCursorLeft"
            isComposingOrPending = false
        }

        override fun commitText(text: String) {
            actions += "commitText:$text"
        }

        override fun sendCursorLeft() {
            actions += "cursorLeft"
        }

        override fun chooseExternalCandidate(index: Int) {
            actions += "chooseExternal:$index"
            hasExternalCandidates = false
        }
    }

    private fun pressDown(
        controller: PhysicalKeyboardController,
        keyCode: Int,
        metaState: Int = 0,
        repeatCount: Int = 0,
        unicodeChar: Int = 0,
    ): Boolean {
        val event = KeyEvent(KeyEvent.ACTION_DOWN, keyCode)
        return controller.onKeyDown(keyCode, metaState, repeatCount, unicodeChar, event)
    }

    private fun releaseUp(controller: PhysicalKeyboardController, keyCode: Int): Boolean {
        val event = KeyEvent(KeyEvent.ACTION_UP, keyCode)
        return controller.onKeyUp(keyCode, event)
    }

    @Test
    fun digitOneSelectsCandidateOneDuringComposingAndPendingInput() {
        val host = FakeHost()
        val controller = PhysicalKeyboardController(host)

        host.isComposingOrPending = true
        assertTrue(pressDown(controller, KeyEvent.KEYCODE_1))
        assertTrue(releaseUp(controller, KeyEvent.KEYCODE_1))
        assertEquals(listOf("selectByIndex:0:${KeyEvent.KEYCODE_1}"), host.actions)

        host.actions.clear()
        host.isComposingOrPending = true
        host.pageStartIndex = 9
        assertTrue(pressDown(controller, KeyEvent.KEYCODE_3))
        assertTrue(releaseUp(controller, KeyEvent.KEYCODE_3))
        assertEquals(listOf("selectByIndex:11:${KeyEvent.KEYCODE_3}"), host.actions)
        assertTrue(host.resetTempCaseCount >= 2)
    }

    @Test
    fun associatingStateSupportsDigitSpaceNavigationAndDismissal() {
        val host = FakeHost()
        val controller = PhysicalKeyboardController(host)

        host.isAssociating = true
        assertTrue(pressDown(controller, KeyEvent.KEYCODE_DPAD_RIGHT))
        assertTrue(releaseUp(controller, KeyEvent.KEYCODE_DPAD_RIGHT))
        assertTrue(pressDown(controller, KeyEvent.KEYCODE_1))
        assertTrue(releaseUp(controller, KeyEvent.KEYCODE_1))

        host.isAssociating = true
        host.highlightedCandidateIndex = 2
        assertTrue(pressDown(controller, KeyEvent.KEYCODE_DPAD_CENTER))
        assertTrue(releaseUp(controller, KeyEvent.KEYCODE_DPAD_CENTER))

        host.isAssociating = true
        assertTrue(pressDown(controller, KeyEvent.KEYCODE_ESCAPE))
        assertTrue(releaseUp(controller, KeyEvent.KEYCODE_ESCAPE))

        host.isAssociating = true
        assertFalse(pressDown(controller, KeyEvent.KEYCODE_DEL))
        assertFalse(releaseUp(controller, KeyEvent.KEYCODE_DEL))

        host.isAssociating = true
        assertFalse(pressDown(controller, KeyEvent.KEYCODE_ENTER))

        assertEquals(
            listOf(
                "stepHighlight:1",
                "selectByIndex:0:${KeyEvent.KEYCODE_1}",
                "spaceKey:2:false",
                "dismissPredictions",
                "dismissPredictions",
                "dismissPredictions",
            ),
            host.actions,
        )
    }

    @Test
    fun digitsPassThroughWhenIdleInChineseMode() {
        val host = FakeHost()
        val controller = PhysicalKeyboardController(host)

        assertFalse(pressDown(controller, KeyEvent.KEYCODE_1))
        assertFalse(releaseUp(controller, KeyEvent.KEYCODE_1))
        assertFalse(pressDown(controller, KeyEvent.KEYCODE_0))
        assertFalse(releaseUp(controller, KeyEvent.KEYCODE_0))
        assertTrue(host.actions.isEmpty())
    }

    @Test
    fun keyRolloverPreservesDownOrderAndPairedUpConsumption() {
        val host = FakeHost()
        val controller = PhysicalKeyboardController(host)

        val nEvent = KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_N)
        val iEvent = KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_I)
        val oneEvent = KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_1)

        assertTrue(controller.onKeyDown(KeyEvent.KEYCODE_N, 0, 0, 'n'.code, nEvent))
        assertTrue(controller.onKeyDown(KeyEvent.KEYCODE_I, 0, 0, 'i'.code, iEvent))
        assertTrue(controller.onKeyDown(KeyEvent.KEYCODE_1, 0, 0, '1'.code, oneEvent))

        assertTrue(releaseUp(controller, KeyEvent.KEYCODE_1))
        assertTrue(releaseUp(controller, KeyEvent.KEYCODE_I))
        assertTrue(releaseUp(controller, KeyEvent.KEYCODE_N))
        assertFalse(releaseUp(controller, KeyEvent.KEYCODE_N))

        assertEquals(
            listOf(
                "normalKey",
                "normalKey",
                "selectByIndex:0:${KeyEvent.KEYCODE_1}",
            ),
            host.actions,
        )
        assertEquals(listOf(nEvent, iEvent), host.sentNormalEvents)
    }

    @Test
    fun englishPasswordAndNumberFieldsPassThroughWithoutDoubleDispatch() {
        val host = FakeHost()
        val controller = PhysicalKeyboardController(host)

        host.isChineseMode = false
        host.isEnglishMode = true
        val englishCodes = listOf(
            KeyEvent.KEYCODE_A,
            KeyEvent.KEYCODE_SPACE,
            KeyEvent.KEYCODE_ENTER,
            KeyEvent.KEYCODE_DPAD_LEFT,
            KeyEvent.KEYCODE_1,
        )
        for (code in englishCodes) {
            assertFalse(pressDown(controller, code))
            assertFalse(releaseUp(controller, code))
        }

        host.isChineseMode = true
        host.isEnglishMode = false
        host.isPasswordField = true
        assertFalse(pressDown(controller, KeyEvent.KEYCODE_A))
        assertFalse(pressDown(controller, KeyEvent.KEYCODE_1))

        host.isPasswordField = false
        host.isNumberField = true
        assertFalse(pressDown(controller, KeyEvent.KEYCODE_5))
        assertFalse(pressDown(controller, KeyEvent.KEYCODE_SPACE))
        assertTrue(host.actions.isEmpty())
    }

    @Test
    fun ctrlSpaceSwitchesLanguageWhileOtherShortcutsPassThrough() {
        val host = FakeHost()
        val controller = PhysicalKeyboardController(host)

        assertFalse(pressDown(controller, KeyEvent.KEYCODE_C, metaState = KeyEvent.META_CTRL_ON))
        assertFalse(releaseUp(controller, KeyEvent.KEYCODE_C))
        assertFalse(pressDown(controller, KeyEvent.KEYCODE_A, metaState = KeyEvent.META_META_ON))
        assertFalse(pressDown(controller, KeyEvent.KEYCODE_TAB, metaState = KeyEvent.META_ALT_ON))

        host.isComposingOrPending = true
        host.highlightedCandidateIndex = 2
        assertTrue(pressDown(controller, KeyEvent.KEYCODE_SPACE, metaState = KeyEvent.META_CTRL_ON))
        assertTrue(releaseUp(controller, KeyEvent.KEYCODE_SPACE))
        assertEquals(listOf("switchLang:2"), host.actions)
        assertTrue(host.isEnglishMode)

        host.actions.clear()
        host.isComposingOrPending = false
        assertTrue(pressDown(controller, KeyEvent.KEYCODE_SPACE, metaState = KeyEvent.META_CTRL_ON))
        assertTrue(releaseUp(controller, KeyEvent.KEYCODE_SPACE))
        assertEquals(listOf("switchLang:null"), host.actions)
        assertTrue(host.isChineseMode)
    }

    @Test
    fun repeatDeleteContinuesUntilKeyUpWhileIdleDeletePassesThrough() {
        val host = FakeHost()
        val controller = PhysicalKeyboardController(host)

        assertFalse(pressDown(controller, KeyEvent.KEYCODE_DEL, repeatCount = 0))
        assertFalse(releaseUp(controller, KeyEvent.KEYCODE_DEL))

        host.isComposingOrPending = true
        assertTrue(pressDown(controller, KeyEvent.KEYCODE_DEL, repeatCount = 0))
        host.isComposingOrPending = false
        assertTrue(pressDown(controller, KeyEvent.KEYCODE_DEL, repeatCount = 1))
        assertTrue(releaseUp(controller, KeyEvent.KEYCODE_DEL))
        assertEquals(listOf("deleteKey", "deleteKey"), host.actions)
    }

    @Test
    fun chinesePunctuationRespectsComposingOrderPairingAndEmailField() {
        val host = FakeHost()
        val controller = PhysicalKeyboardController(host)

        host.isComposingOrPending = true
        assertTrue(pressDown(controller, KeyEvent.KEYCODE_COMMA))
        assertTrue(releaseUp(controller, KeyEvent.KEYCODE_COMMA))

        assertTrue(pressDown(controller, KeyEvent.KEYCODE_SLASH, metaState = KeyEvent.META_SHIFT_ON))
        assertTrue(releaseUp(controller, KeyEvent.KEYCODE_SLASH))

        host.isSymbolPairEnabled = true
        assertTrue(pressDown(controller, KeyEvent.KEYCODE_9, metaState = KeyEvent.META_SHIFT_ON))
        assertTrue(releaseUp(controller, KeyEvent.KEYCODE_9))

        host.isEmailOrUriField = true
        host.isComposingOrPending = true
        assertTrue(pressDown(controller, KeyEvent.KEYCODE_PERIOD))
        assertTrue(releaseUp(controller, KeyEvent.KEYCODE_PERIOD))
        host.isComposingOrPending = false
        assertFalse(pressDown(controller, KeyEvent.KEYCODE_PERIOD))

        assertEquals(
            listOf(
                "commitThenText:，:false",
                "commitText:？",
                "commitText:（）",
                "cursorLeft",
                "commitThenText:.:false",
            ),
            host.actions,
        )
    }

    @Test
    fun navigationKeysPageAndSelectHighlightedCandidateOnlyWhileComposing() {
        val host = FakeHost()
        val controller = PhysicalKeyboardController(host)

        assertFalse(pressDown(controller, KeyEvent.KEYCODE_DPAD_RIGHT))
        assertFalse(pressDown(controller, KeyEvent.KEYCODE_DPAD_UP))
        assertFalse(pressDown(controller, KeyEvent.KEYCODE_DPAD_DOWN))
        assertFalse(pressDown(controller, KeyEvent.KEYCODE_TAB))
        assertFalse(pressDown(controller, KeyEvent.KEYCODE_MINUS))
        assertFalse(pressDown(controller, KeyEvent.KEYCODE_EQUALS))

        host.isComposingOrPending = true
        assertTrue(pressDown(controller, KeyEvent.KEYCODE_DPAD_RIGHT))
        assertTrue(releaseUp(controller, KeyEvent.KEYCODE_DPAD_RIGHT))
        assertTrue(pressDown(controller, KeyEvent.KEYCODE_EQUALS))
        assertTrue(releaseUp(controller, KeyEvent.KEYCODE_EQUALS))
        assertTrue(pressDown(controller, KeyEvent.KEYCODE_MINUS))
        assertTrue(releaseUp(controller, KeyEvent.KEYCODE_MINUS))
        assertTrue(pressDown(controller, KeyEvent.KEYCODE_DPAD_RIGHT))
        assertTrue(releaseUp(controller, KeyEvent.KEYCODE_DPAD_RIGHT))
        assertTrue(pressDown(controller, KeyEvent.KEYCODE_SPACE))
        assertTrue(releaseUp(controller, KeyEvent.KEYCODE_SPACE))

        host.isComposingOrPending = true
        assertTrue(pressDown(controller, KeyEvent.KEYCODE_ESCAPE))
        assertTrue(releaseUp(controller, KeyEvent.KEYCODE_ESCAPE))

        assertEquals(
            listOf(
                "stepHighlight:1",
                "stepPage:1",
                "stepPage:-1",
                "stepHighlight:1",
                "spaceKey:1:true",
                "clearComposition",
                "resetNavigation",
            ),
            host.actions,
        )
    }

    @Test
    fun apostropheDuringComposingDispatchesNormalKeyWhileIdleCommitsChineseQuote() {
        val host = FakeHost()
        val controller = PhysicalKeyboardController(host)

        host.isComposingOrPending = true
        assertTrue(pressDown(controller, KeyEvent.KEYCODE_APOSTROPHE))
        assertTrue(releaseUp(controller, KeyEvent.KEYCODE_APOSTROPHE))
        assertTrue(pressDown(controller, KeyEvent.KEYCODE_SEMICOLON))
        assertTrue(releaseUp(controller, KeyEvent.KEYCODE_SEMICOLON))

        host.isComposingOrPending = false
        assertTrue(pressDown(controller, KeyEvent.KEYCODE_APOSTROPHE))
        assertTrue(releaseUp(controller, KeyEvent.KEYCODE_APOSTROPHE))

        assertEquals(
            listOf(
                "normalKey",
                "commitThenText:；:false",
                "commitText:‘",
            ),
            host.actions,
        )
    }
}
