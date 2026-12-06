package org.bitfennec.lime.inputmethod

import android.view.KeyEvent
import org.bitfennec.lime.data.emojicon.EmojiconData.SymbolPreset
import org.bitfennec.lime.utils.KeyEventUtils

class PhysicalKeyboardController(private val host: Host) {

    interface Host {
        val isChineseMode: Boolean
        val isEnglishMode: Boolean
        val isPasswordField: Boolean
        val isNumberField: Boolean
        val isEmailOrUriField: Boolean
        val isSymbolPairEnabled: Boolean
        val isVoiceModalActive: Boolean
        val isTextEditMode: Boolean
        val hasExternalCandidates: Boolean
        val isComposingOrPending: Boolean
        val isAssociating: Boolean
        val highlightedCandidateIndex: Int
        val pageStartIndex: Int

        fun stepCandidateHighlight(delta: Int)
        fun stepCandidatePage(deltaPages: Int)
        fun resetCandidateNavigation()
        fun onLanguageSwitched(commitPendingCandidateIndex: Int?)
        fun sendNormalKey(event: KeyEvent)
        fun sendDeleteKey()
        fun sendSpaceKey(selectedIndex: Int, insertSpace: Boolean)
        fun sendEnterKey()
        fun sendClearComposition()
        fun dismissPredictions()
        fun resetTemporaryCharCase()
        fun sendSelectCandidateByIndex(index: Int, fallbackKeyCode: Int)
        fun sendCommitThenText(text: String, moveCursorLeft: Boolean)
        fun commitText(text: String)
        fun sendCursorLeft()
        fun chooseExternalCandidate(index: Int)
    }

    private data class PunctuationOutput(
        val text: String,
        val moveCursorLeft: Boolean = false,
    )

    private val consumedDownKeyCodes = HashSet<Int>()
    private var openDoubleQuote = true
    private var openSingleQuote = true

    fun reset() {
        consumedDownKeyCodes.clear()
        openDoubleQuote = true
        openSingleQuote = true
    }

    fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        return onKeyDown(
            keyCode = keyCode,
            metaState = event.metaState,
            repeatCount = event.repeatCount,
            unicodeChar = event.unicodeChar,
            event = event,
        )
    }

    internal fun onKeyDown(
        keyCode: Int,
        metaState: Int,
        repeatCount: Int,
        unicodeChar: Int,
        event: KeyEvent,
    ): Boolean {
        if (host.isTextEditMode) return false
        if (host.isVoiceModalActive) {
            return if (keyCode != KeyEvent.KEYCODE_BACK) consume(keyCode) else false
        }

        val isShift = (metaState and KeyEvent.META_SHIFT_ON) != 0
        val isCtrl = (metaState and KeyEvent.META_CTRL_ON) != 0
        val isAlt = (metaState and KeyEvent.META_ALT_ON) != 0
        val isMeta = (metaState and KeyEvent.META_META_ON) != 0

        if (isAlt || isMeta) return false

        if ((isCtrl && keyCode == KeyEvent.KEYCODE_SPACE) || keyCode == KeyEvent.KEYCODE_LANGUAGE_SWITCH) {
            if (repeatCount == 0) {
                val pendingIndex = if (host.isComposingOrPending) host.highlightedCandidateIndex else null
                host.onLanguageSwitched(pendingIndex)
                openDoubleQuote = true
                openSingleQuote = true
            }
            return consume(keyCode)
        }

        if (isCtrl) return false

        if (host.isPasswordField || host.isNumberField || host.isEnglishMode || !host.isChineseMode) {
            return false
        }

        val composing = host.isComposingOrPending || host.hasExternalCandidates
        val associating = !composing && host.isAssociating
        val hasSelectableCandidates = composing || associating

        return when {
            keyCode == KeyEvent.KEYCODE_DEL -> {
                if (composing || (repeatCount > 0 && keyCode in consumedDownKeyCodes)) {
                    host.sendDeleteKey()
                    consume(keyCode)
                } else {
                    passThrough(associating, repeatCount)
                }
            }

            keyCode == KeyEvent.KEYCODE_ESCAPE -> {
                if (composing) {
                    if (repeatCount == 0) {
                        host.sendClearComposition()
                        host.resetCandidateNavigation()
                    }
                    consume(keyCode)
                } else if (associating) {
                    if (repeatCount == 0) host.dismissPredictions()
                    consume(keyCode)
                } else {
                    false
                }
            }

            keyCode == KeyEvent.KEYCODE_SPACE || keyCode == KeyEvent.KEYCODE_DPAD_CENTER -> {
                if (hasSelectableCandidates) {
                    if (repeatCount == 0) {
                        if (host.hasExternalCandidates) {
                            host.chooseExternalCandidate(host.highlightedCandidateIndex)
                        } else {
                            host.sendSpaceKey(
                                selectedIndex = host.highlightedCandidateIndex,
                                insertSpace = keyCode == KeyEvent.KEYCODE_SPACE,
                            )
                        }
                    }
                    consume(keyCode)
                } else {
                    false
                }
            }

            keyCode == KeyEvent.KEYCODE_ENTER || keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                if (composing) {
                    if (repeatCount == 0) {
                        if (host.hasExternalCandidates) {
                            host.chooseExternalCandidate(host.highlightedCandidateIndex)
                        } else {
                            host.sendEnterKey()
                        }
                    }
                    consume(keyCode)
                } else {
                    passThrough(associating, repeatCount)
                }
            }

            keyCode == KeyEvent.KEYCODE_DPAD_LEFT -> {
                if (hasSelectableCandidates) {
                    host.stepCandidateHighlight(-1)
                    consume(keyCode)
                } else {
                    false
                }
            }

            keyCode == KeyEvent.KEYCODE_DPAD_RIGHT -> {
                if (hasSelectableCandidates) {
                    host.stepCandidateHighlight(1)
                    consume(keyCode)
                } else {
                    false
                }
            }

            keyCode == KeyEvent.KEYCODE_DPAD_UP || keyCode == KeyEvent.KEYCODE_PAGE_UP -> {
                if (hasSelectableCandidates) {
                    host.stepCandidatePage(-1)
                    consume(keyCode)
                } else {
                    false
                }
            }

            keyCode == KeyEvent.KEYCODE_DPAD_DOWN || keyCode == KeyEvent.KEYCODE_PAGE_DOWN -> {
                if (hasSelectableCandidates) {
                    host.stepCandidatePage(1)
                    consume(keyCode)
                } else {
                    false
                }
            }

            !isShift && keyCode == KeyEvent.KEYCODE_MINUS -> {
                if (hasSelectableCandidates) {
                    host.stepCandidatePage(-1)
                    consume(keyCode)
                } else {
                    false
                }
            }

            !isShift && keyCode == KeyEvent.KEYCODE_EQUALS -> {
                if (hasSelectableCandidates) {
                    host.stepCandidatePage(1)
                    consume(keyCode)
                } else {
                    false
                }
            }

            keyCode == KeyEvent.KEYCODE_TAB -> false

            keyCode in KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z -> {
                if (!isShift) {
                    if (repeatCount == 0) {
                        host.sendNormalKey(event)
                    }
                    consume(keyCode)
                } else if (composing) {
                    if (repeatCount == 0) {
                        val upper = ('A'.code + (keyCode - KeyEvent.KEYCODE_A)).toChar().toString()
                        host.sendCommitThenText(upper, moveCursorLeft = false)
                    }
                    consume(keyCode)
                } else {
                    passThrough(associating, repeatCount)
                }
            }

            !isShift && keyCode in KeyEvent.KEYCODE_1..KeyEvent.KEYCODE_9 -> {
                if (hasSelectableCandidates) {
                    if (repeatCount == 0) {
                        val index = host.pageStartIndex + (keyCode - KeyEvent.KEYCODE_1)
                        if (host.hasExternalCandidates) {
                            host.chooseExternalCandidate(index)
                        } else {
                            host.sendSelectCandidateByIndex(index, fallbackKeyCode = keyCode)
                        }
                    }
                    consume(keyCode)
                } else {
                    false
                }
            }

            !isShift && keyCode == KeyEvent.KEYCODE_0 -> {
                if (composing) {
                    if (repeatCount == 0) {
                        host.sendCommitThenText("0", moveCursorLeft = false)
                    }
                    consume(keyCode)
                } else {
                    passThrough(associating, repeatCount)
                }
            }

            keyCode in KeyEvent.KEYCODE_NUMPAD_0..KeyEvent.KEYCODE_NUMPAD_9 -> {
                if (composing) {
                    if (repeatCount == 0) {
                        val digit = ('0'.code + (keyCode - KeyEvent.KEYCODE_NUMPAD_0)).toChar().toString()
                        host.sendCommitThenText(digit, moveCursorLeft = false)
                    }
                    consume(keyCode)
                } else {
                    passThrough(associating, repeatCount)
                }
            }

            !isShift && keyCode == KeyEvent.KEYCODE_APOSTROPHE && composing -> {
                if (repeatCount == 0) {
                    host.sendNormalKey(event)
                }
                consume(keyCode)
            }

            else -> handlePunctuationOrSymbol(keyCode, isShift, repeatCount, unicodeChar, composing, associating)
        }
    }

    fun onKeyUp(keyCode: Int, @Suppress("UNUSED_PARAMETER") event: KeyEvent): Boolean {
        return consumedDownKeyCodes.remove(keyCode)
    }

    private fun handlePunctuationOrSymbol(
        keyCode: Int,
        isShift: Boolean,
        repeatCount: Int,
        unicodeChar: Int,
        composing: Boolean,
        associating: Boolean,
    ): Boolean {
        val mapped = if (host.isEmailOrUriField) {
            null
        } else {
            resolveChinesePunctuation(keyCode, isShift, repeatCount == 0)
        }
        if (mapped != null) {
            if (repeatCount == 0) {
                if (composing) {
                    host.sendCommitThenText(mapped.text, mapped.moveCursorLeft)
                } else {
                    host.commitText(mapped.text)
                    if (mapped.moveCursorLeft) {
                        host.sendCursorLeft()
                    }
                }
            }
            return consume(keyCode)
        }

        if (!composing) {
            return passThrough(associating, repeatCount)
        }

        val fallbackText = resolveAsciiSymbolText(keyCode, isShift, unicodeChar) ?: return false
        if (repeatCount == 0) {
            host.sendCommitThenText(fallbackText, moveCursorLeft = false)
        }
        return consume(keyCode)
    }

    // Limit: Bundled Rime schemas define no punctuator map; revisit if schema-level punctuator tables are added.
    private fun resolveChinesePunctuation(
        keyCode: Int,
        isShift: Boolean,
        advanceQuoteState: Boolean,
    ): PunctuationOutput? {
        val pairEnabled = host.isSymbolPairEnabled
        if (isShift) {
            return when (keyCode) {
                KeyEvent.KEYCODE_1 -> PunctuationOutput("！")
                KeyEvent.KEYCODE_4 -> PunctuationOutput("￥")
                KeyEvent.KEYCODE_6 -> PunctuationOutput("……")
                KeyEvent.KEYCODE_9 -> pairedOutput("（", pairEnabled)
                KeyEvent.KEYCODE_0 -> PunctuationOutput("）")
                KeyEvent.KEYCODE_MINUS -> PunctuationOutput("——")
                KeyEvent.KEYCODE_SEMICOLON -> PunctuationOutput("：")
                KeyEvent.KEYCODE_APOSTROPHE -> {
                    if (pairEnabled) {
                        pairedOutput("“", true)
                    } else {
                        val quote = if (openDoubleQuote) "“" else "”"
                        if (advanceQuoteState) openDoubleQuote = !openDoubleQuote
                        PunctuationOutput(quote)
                    }
                }
                KeyEvent.KEYCODE_COMMA -> pairedOutput("《", pairEnabled)
                KeyEvent.KEYCODE_PERIOD -> PunctuationOutput("》")
                KeyEvent.KEYCODE_SLASH -> PunctuationOutput("？")
                KeyEvent.KEYCODE_LEFT_BRACKET -> pairedOutput("｛", pairEnabled)
                KeyEvent.KEYCODE_RIGHT_BRACKET -> PunctuationOutput("｝")
                KeyEvent.KEYCODE_GRAVE -> PunctuationOutput("～")
                else -> null
            }
        }
        return when (keyCode) {
            KeyEvent.KEYCODE_COMMA -> PunctuationOutput("，")
            KeyEvent.KEYCODE_PERIOD -> PunctuationOutput("。")
            KeyEvent.KEYCODE_SEMICOLON -> PunctuationOutput("；")
            KeyEvent.KEYCODE_BACKSLASH -> PunctuationOutput("、")
            KeyEvent.KEYCODE_LEFT_BRACKET -> pairedOutput("【", pairEnabled)
            KeyEvent.KEYCODE_RIGHT_BRACKET -> PunctuationOutput("】")
            KeyEvent.KEYCODE_GRAVE -> PunctuationOutput("·")
            KeyEvent.KEYCODE_APOSTROPHE -> {
                if (pairEnabled) {
                    pairedOutput("‘", true)
                } else {
                    val quote = if (openSingleQuote) "‘" else "’"
                    if (advanceQuoteState) openSingleQuote = !openSingleQuote
                    PunctuationOutput(quote)
                }
            }
            else -> null
        }
    }

    private fun pairedOutput(opening: String, pairEnabled: Boolean): PunctuationOutput {
        val closing = if (pairEnabled) SymbolPreset[opening] else null
        return if (closing != null) {
            PunctuationOutput(opening + closing, moveCursorLeft = true)
        } else {
            PunctuationOutput(opening, moveCursorLeft = false)
        }
    }

    private fun resolveAsciiSymbolText(keyCode: Int, isShift: Boolean, unicodeChar: Int): String? {
        if (unicodeChar > 0 && !Character.isISOControl(unicodeChar)) {
            return unicodeChar.toChar().toString()
        }
        if (isShift) {
            return when (keyCode) {
                KeyEvent.KEYCODE_1 -> "!"
                KeyEvent.KEYCODE_2 -> "@"
                KeyEvent.KEYCODE_3 -> "#"
                KeyEvent.KEYCODE_4 -> "$"
                KeyEvent.KEYCODE_5 -> "%"
                KeyEvent.KEYCODE_6 -> "^"
                KeyEvent.KEYCODE_7 -> "&"
                KeyEvent.KEYCODE_8 -> "*"
                KeyEvent.KEYCODE_9 -> "("
                KeyEvent.KEYCODE_0 -> ")"
                KeyEvent.KEYCODE_MINUS -> "_"
                KeyEvent.KEYCODE_EQUALS -> "+"
                KeyEvent.KEYCODE_LEFT_BRACKET -> "{"
                KeyEvent.KEYCODE_RIGHT_BRACKET -> "}"
                KeyEvent.KEYCODE_BACKSLASH -> "|"
                KeyEvent.KEYCODE_SEMICOLON -> ":"
                KeyEvent.KEYCODE_APOSTROPHE -> "\""
                KeyEvent.KEYCODE_COMMA -> "<"
                KeyEvent.KEYCODE_PERIOD -> ">"
                KeyEvent.KEYCODE_SLASH -> "?"
                KeyEvent.KEYCODE_GRAVE -> "~"
                else -> null
            }
        }
        val resolved = KeyEventUtils.getResolvedKeyChar(keyCode, 0)
        return if (resolved > 0) resolved.toChar().toString() else null
    }

    private fun passThrough(associating: Boolean, repeatCount: Int): Boolean {
        if (associating && repeatCount == 0) host.dismissPredictions()
        return false
    }

    private fun consume(keyCode: Int): Boolean {
        host.resetTemporaryCharCase()
        consumedDownKeyCodes.add(keyCode)
        return true
    }

    companion object {
        const val CANDIDATE_PAGE_SIZE = 9
    }
}
