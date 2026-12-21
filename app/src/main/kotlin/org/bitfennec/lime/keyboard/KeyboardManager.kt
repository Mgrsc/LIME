package org.bitfennec.lime.keyboard

import org.bitfennec.lime.application.Launcher
import org.bitfennec.lime.manager.InputModeSwitcher
import org.bitfennec.lime.keyboard.container.BaseContainer
import org.bitfennec.lime.keyboard.container.CandidatesContainer
import org.bitfennec.lime.keyboard.container.ClipBoardContainer
import org.bitfennec.lime.keyboard.container.HandwritingContainer
import org.bitfennec.lime.keyboard.container.InputBaseContainer
import org.bitfennec.lime.keyboard.container.InputViewParent
import org.bitfennec.lime.keyboard.container.QwertyContainer
import org.bitfennec.lime.keyboard.container.SettingsContainer
import org.bitfennec.lime.keyboard.container.SymbolContainer
import org.bitfennec.lime.keyboard.container.T9TextContainer
import org.bitfennec.lime.keyboard.container.TextEditContainer
import org.bitfennec.lime.keyboard.container.VoiceDownloadContainer
import org.bitfennec.lime.prefs.AppPrefs

/**
 * Keyboard display and container manager.
 */
class KeyboardManager {
    enum class KeyboardType {
        T9, QWERTY, QWERTYABC, NUMBER, SYMBOL, SETTINGS, HANDWRITING, CANDIDATES, ClipBoard, TEXTEDIT, VOICE_DOWNLOAD
    }
    private var mInputView: InputView? = null
    val inputView: InputView?
        get() = mInputView
    private var mKeyboardRootView: InputViewParent? = null
    private val keyboards = HashMap<KeyboardType, BaseContainer?>()
    private var keyboardSurface: KeyboardSurface? = null
    var currentContainer: BaseContainer? = null
        private set

    fun setData(keyboardRootView: InputViewParent, inputView: InputView) {
        keyboards.clear()
        keyboardSurface?.detach()
        keyboardSurface = null
        mKeyboardRootView?.clearViews()
        currentContainer = null
        mKeyboardRootView = keyboardRootView
        mInputView = inputView
    }

    fun clearKeyboard() {
        if (currentContainer is HandwritingContainer) {
            mInputView?.endHandwritingSession()
        }
        keyboards.clear()
        keyboardSurface?.detach()
        keyboardSurface = null
        currentContainer = null
        mKeyboardRootView?.clearViews()
        mInputView?.let { iv ->
            iv.initView(iv.context)
            switchKeyboard()
        }
    }

    fun trimMemory() {
        keyboardSurface?.releaseBuffer()
        (keyboards[KeyboardType.HANDWRITING] as? HandwritingContainer)?.handwritingKeyboard?.releaseBuffer()
    }

    fun release() {
        if (currentContainer is HandwritingContainer) {
            mInputView?.endHandwritingSession()
        }
        keyboards.clear()
        keyboardSurface?.detach()
        keyboardSurface = null
        currentContainer = null
        mKeyboardRootView?.clearViews()
        mKeyboardRootView = null
        mInputView = null
    }

    fun switchKeyboard(layout: Int = InputModeSwitcher.skbLayout) {
        val keyboardName = when (layout) {
            InputModeSwitcher.MASK_SKB_LAYOUT_QWERTY_PINYIN -> KeyboardType.QWERTY
            InputModeSwitcher.MASK_SKB_LAYOUT_QWERTY_ABC -> KeyboardType.QWERTYABC
            InputModeSwitcher.MASK_SKB_LAYOUT_HANDWRITING -> KeyboardType.HANDWRITING
            InputModeSwitcher.MASK_SKB_LAYOUT_NUMBER -> KeyboardType.NUMBER
            else -> KeyboardType.T9
        }
        switchKeyboard(keyboardName)
        mInputView?.updateCandidateBar()
    }

    fun switchKeyboard(keyboardName: KeyboardType) {
        val rootView = mKeyboardRootView ?: return
        val iv = mInputView ?: return
        var container = keyboards[keyboardName]
        val isNewContainer = container == null
        if (container == null) {
            container = when (keyboardName) {
                KeyboardType.CANDIDATES ->  CandidatesContainer(Launcher.instance.context, iv)
                KeyboardType.HANDWRITING -> HandwritingContainer(Launcher.instance.context, iv)
                KeyboardType.NUMBER -> T9TextContainer(Launcher.instance.context, iv, InputModeSwitcher.MASK_SKB_LAYOUT_NUMBER, inputKeyboardSurface(iv))
                KeyboardType.QWERTY -> QwertyContainer(Launcher.instance.context, iv, InputModeSwitcher.MASK_SKB_LAYOUT_QWERTY_PINYIN, inputKeyboardSurface(iv))
                KeyboardType.SETTINGS -> SettingsContainer(Launcher.instance.context, iv)
                KeyboardType.SYMBOL -> SymbolContainer(Launcher.instance.context, iv)
                KeyboardType.QWERTYABC -> QwertyContainer(Launcher.instance.context, iv, InputModeSwitcher.MASK_SKB_LAYOUT_QWERTY_ABC, inputKeyboardSurface(iv))
                KeyboardType.ClipBoard -> ClipBoardContainer(Launcher.instance.context, iv)
                KeyboardType.TEXTEDIT -> TextEditContainer(Launcher.instance.context, iv)
                KeyboardType.VOICE_DOWNLOAD -> VoiceDownloadContainer(Launcher.instance.context, iv)
                else ->  T9TextContainer(Launcher.instance.context, iv, AppPrefs.getInstance().internal.inputDefaultMode.getValue() and InputModeSwitcher.MASK_SKB_LAYOUT, inputKeyboardSurface(iv))
            }
            keyboards[keyboardName] = container
        }
        if (currentContainer !== container) {
            (currentContainer as? InputBaseContainer)?.cancelActiveTouch()
            if (currentContainer is HandwritingContainer && container !is HandwritingContainer) {
                if (container !is CandidatesContainer) {
                    iv.endHandwritingSession()
                }
                org.bitfennec.lime.core.HandwritingEngine.scheduleIdleUnload(60_000L)
            }
        }
        if (isNewContainer || container is InputBaseContainer || container is TextEditContainer) {
            container.updateSkbLayout()
        }
        rootView.showView(container)
        currentContainer = container
    }

    val isInputKeyboard: Boolean
        get() = currentContainer is InputBaseContainer

    private fun inputKeyboardSurface(inputView: InputView): KeyboardSurface {
        val current = keyboardSurface
        if (current != null) return current
        val created = KeyboardSurface(Launcher.instance.context, inputView)
        keyboardSurface = created
        return created
    }

    companion object {
        val instance: KeyboardManager by lazy(LazyThreadSafetyMode.NONE) {
            KeyboardManager()
        }
    }
}
