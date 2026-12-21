package org.bitfennec.lime.candidate

import android.annotation.SuppressLint
import android.content.Context
import android.view.LayoutInflater
import android.widget.RelativeLayout
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import kotlinx.coroutines.Job
import org.bitfennec.lime.R
import org.bitfennec.lime.core.CandidateListItem
import org.bitfennec.lime.data.theme.ThemeManager
import org.bitfennec.lime.environment.ImeEnvironment
import org.bitfennec.lime.inputmethod.EnginePipeline
import org.bitfennec.lime.keyboard.KeyboardManager
import org.bitfennec.lime.manager.InputModeSwitcher
import org.bitfennec.lime.prefs.AppPrefs.Companion.getInstance
import org.bitfennec.lime.prefs.behavior.SkbMenuMode
import org.bitfennec.lime.service.DecodingInfo
import org.bitfennec.lime.service.ImeService
import org.bitfennec.lime.utils.DevicesUtils
import org.bitfennec.lime.utils.bottomPadding
import org.bitfennec.lime.utils.collectWhenStarted
import org.bitfennec.lime.utils.dp
import org.bitfennec.lime.utils.leftPadding
import kotlin.math.max

@SuppressLint("ViewConstructor")
class CandidateView(context: Context, private val service: ImeService) : RelativeLayout(context) {

    private var mHorizontalCutoutWidth: Int = 0
    private var mFloatCandidateBarWidth: Int = 0
    private val appPrefs = getInstance()
    private val mChoiceNotifier = ChoiceNotifier()
    var mSkbRoot: RelativeLayout
    var mSkbCandidatesBarView: FloatCandidateBar
    private var candidatesFlowJob: Job? = null
    private var engineStateFlowJob: Job? = null

    init {
        initDisplayCutout()
        mFloatCandidateBarWidth = FloatCandidateBar.computeBarWidth()
        mSkbRoot = LayoutInflater.from(context).inflate(R.layout.candidate_container, this, false) as RelativeLayout
        addView(mSkbRoot)
        mSkbCandidatesBarView = mSkbRoot.findViewById(R.id.candidates_bar)
        initView()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        startFlowCollectors()
    }

    override fun onDetachedFromWindow() {
        stopFlowCollectors()
        super.onDetachedFromWindow()
    }

    private fun startFlowCollectors() {
        stopFlowCollectors()
        candidatesFlowJob = service.collectWhenStarted(DecodingInfo.candidatesFlow) {
            mSkbCandidatesBarView.showCandidates(skipUnchanged = true)
        }
        engineStateFlowJob = service.collectWhenStarted(EnginePipeline.stateFlow) {
            mSkbCandidatesBarView.showCandidates(skipUnchanged = true)
        }
    }

    fun stopFlowCollectors() {
        candidatesFlowJob?.cancel()
        candidatesFlowJob = null
        engineStateFlowJob?.cancel()
        engineStateFlowJob = null
    }

    private fun initDisplayCutout() {
        ViewCompat.setOnApplyWindowInsetsListener(this) { _, insets ->
            val safeLeft = insets.getInsets(WindowInsetsCompat.Type.systemBars()).left
            val safeRight = insets.getInsets(WindowInsetsCompat.Type.systemBars()).right
            val cutout = insets.displayCutout
            val displayCutoutWidth = if (cutout != null) max(cutout.safeInsetLeft, cutout.safeInsetRight) else 0
            mHorizontalCutoutWidth = resources.displayMetrics.widthPixels - safeLeft - safeRight - displayCutoutWidth
            insets
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    fun initView() {
        mFloatCandidateBarWidth = FloatCandidateBar.computeBarWidth()
        mSkbCandidatesBarView.initialize(mChoiceNotifier)
        mSkbRoot.layoutParams.width = mFloatCandidateBarWidth
        updateTheme()
    }

    fun updateTheme() {
        setBackgroundResource(android.R.color.transparent)
        val activeTheme = ThemeManager.activeTheme
        val keyTextColor = activeTheme.keyTextColor
        mSkbCandidatesBarView.updateTheme(keyTextColor)
    }

    fun updatePosition(anchor: FloatArray) {
        val bottom = ImeEnvironment.screenHeight - anchor[1].toInt()
        val diffHight = (ImeEnvironment.hardwareCandidatesAreaHeight * 1.5).toInt()
        leftPadding = if (!ImeEnvironment.isLandscape) 0
        else if (mHorizontalCutoutWidth - anchor[0] > mFloatCandidateBarWidth) anchor[0].toInt() - dp(20)
        else mHorizontalCutoutWidth - mFloatCandidateBarWidth
        bottomPadding = if (bottom > diffHight) bottom - diffHight else bottom + ImeEnvironment.hardwareCandidatesAreaHeight
    }

    fun updateCandidateBar() = mSkbCandidatesBarView.showCandidates()

    fun resetToIdleState(resetEngine: Boolean = true) {
        DecodingInfo.reset(invalidateSession = false, resetEngine = resetEngine)
        mSkbCandidatesBarView.resetNavigation()
    }

    fun chooseAndUpdate(
        candId: Int = mSkbCandidatesBarView.getActiveCandNo(),
        candidate: CandidateListItem? = DecodingInfo.getCandidate(candId),
        explicitSelection: Boolean = false,
    ) {
        val selection = DecodingInfo.chooseDecodingCandidate(candId, candidate, explicitSelection)
        if (selection.text.isNotEmpty()) {
            val modalSessionId = selection.modalSessionId
            if (modalSessionId != null) {
                service.commitModalText(modalSessionId, selection.text)
            } else {
                commitDecInfoText(selection.text)
            }
        }
    }

    inner class ChoiceNotifier internal constructor() : CandidateViewListener {
        override fun onClickChoice(choiceId: Int, candidate: CandidateListItem) {
            DevicesUtils.tryPlayKeyDown()
            DevicesUtils.tryVibrate(KeyboardManager.instance.currentContainer)
            chooseAndUpdate(choiceId, candidate, explicitSelection = true)
        }

        override fun onLongClickChoice(choiceId: Int, candidate: CandidateListItem) {
            if (DecodingInfo.canRemoveUserPrediction(candidate)) {
                DecodingInfo.removeUserPrediction(candidate)
            } else {
                DecodingInfo.deleteCandidate(candidate)
            }
        }

        override fun onClickMore(level: Int) {}

        override fun onClickMenu(skbMenuMode: SkbMenuMode) {}

        override fun onClickClearCandidate() {}
    }

    fun requestHideSelf() = service.requestHideSelf(0)

    private fun commitDecInfoText(resultText: String?) {
        resultText ?: return
        service.commitText(resultText)
        if (InputModeSwitcher.isEnglish) {
            service.finishComposingText()
            if (!InputModeSwitcher.isEmailOrUri && appPrefs.input.abcSpaceAuto.getValue()) service.commitText(" ")
            resetToIdleState()
        }
    }

    fun onStartInput(restarting: Boolean) {
        if (!restarting) resetToIdleState(resetEngine = false)
    }
}
