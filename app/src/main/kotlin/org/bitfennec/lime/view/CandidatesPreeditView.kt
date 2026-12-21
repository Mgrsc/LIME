package org.bitfennec.lime.view

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Typeface
import android.text.Spannable
import android.text.SpannableStringBuilder
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.text.style.UnderlineSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import androidx.appcompat.widget.AppCompatTextView
import androidx.core.graphics.ColorUtils
import org.bitfennec.lime.application.CustomConstant
import org.bitfennec.lime.data.theme.Theme
import org.bitfennec.lime.data.theme.ThemeManager.activeTheme
import org.bitfennec.lime.environment.ImeEnvironment
import org.bitfennec.lime.inputmethod.EngineAction
import org.bitfennec.lime.inputmethod.EnginePipeline
import org.bitfennec.lime.inputmethod.EngineState
import org.bitfennec.lime.inputmethod.CompositionPresentation
import org.bitfennec.lime.utils.DevicesUtils
import org.bitfennec.lime.utils.LimeTypefaces
import org.bitfennec.lime.utils.PreeditCursorDrag
import org.bitfennec.lime.utils.PreeditCursorUtils
import org.bitfennec.lime.utils.dp

/**
 * Preedit composition text container above candidate list.
 */
class CandidatesPreeditView(private val context: Context) {

    val chip: FrameLayout = FrameLayout(context).apply {
        isClickable = true
        visibility = View.GONE
    }

    private val cursorDrag = PreeditCursorDrag(
        touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat(),
        stepDistance = context.dp(CURSOR_DRAG_STEP_DP).toFloat(),
    )
    private var renderedState = EngineState()
    private var gestureRevision: Long? = null
    private var gestureSessionId: Long? = null
    private var lastDispatchedRawCursor: Int? = null
    private var composingScrollGeneration = 0L

    @SuppressLint("ClickableViewAccessibility")
    val composingView: TextView = AppCompatTextView(context).apply {
        isEmojiCompatEnabled = false
        includeFontPadding = true
        typeface = LimeTypefaces.regular
        isFallbackLineSpacing = true
        isSingleLine = true
        maxLines = 1
        setHorizontallyScrolling(true)
        gravity = Gravity.CENTER_VERTICAL or Gravity.START
        setPadding(context.dp(10), context.dp(1), context.dp(10), context.dp(1))
        isClickable = true
        isFocusable = false
        setTextSize(TypedValue.COMPLEX_UNIT_SP, ImeEnvironment.headerComposingTextSize)
        setOnTouchListener { view, event ->
            val textView = view as TextView
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    view.parent?.requestDisallowInterceptTouchEvent(true)
                    gestureRevision = renderedState.composition.revision
                    gestureSessionId = renderedState.sessionId
                    cursorDrag.start(event.x, renderedState.composition.copy(
                        rawCursor = lastDispatchedRawCursor ?: renderedState.composition.rawCursor,
                    ))
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    view.parent?.requestDisallowInterceptTouchEvent(true)
                    if (matchesGesture()) {
                        cursorDrag.move(event.x, ::dispatchCursor)
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (matchesGesture()) {
                        cursorDrag.move(event.x, ::dispatchCursor)
                        if (!cursorDrag.isDragging) {
                            updateCursorFromTouch(textView, event.x)
                            view.performClick()
                        }
                    }
                    gestureRevision = null
                    gestureSessionId = null
                    cursorDrag.reset()
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    gestureRevision = null
                    gestureSessionId = null
                    cursorDrag.reset()
                    true
                }
                else -> false
            }
        }
    }

    init {
        chip.addView(
            composingView,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
    }

    fun updateTheme(theme: Theme) {
        composingView.setTextColor(ColorUtils.setAlphaComponent(theme.keyTextColor, 230))
    }

    fun updateTextSizeAndHeight(useHandwritingLayout: Boolean = false) {
        composingView.setTextSize(TypedValue.COMPLEX_UNIT_SP, ImeEnvironment.headerComposingTextSize)
        val preeditHeight = if (useHandwritingLayout) 0 else ImeEnvironment.heightForcomposingHeader
        val lp = chip.layoutParams
        if (lp != null && lp.height != preeditHeight) {
            lp.height = preeditHeight
            chip.layoutParams = lp
        }
    }

    fun renderMessage(message: String) {
        render(EngineState(composition = CompositionPresentation(text = message)))
    }

    fun render(state: EngineState) {
        val contextChanged = state.sessionId != renderedState.sessionId ||
            state.composition.revision != renderedState.composition.revision
        renderedState = state
        if (contextChanged || lastDispatchedRawCursor == state.composition.rawCursor) {
            lastDispatchedRawCursor = null
        }
        val composing = state.composition.text
        val scrollGeneration = ++composingScrollGeneration
        if (composing.isEmpty()) {
            composingView.text = ""
            composingView.scrollTo(0, 0)
            lastDispatchedRawCursor = null
            gestureRevision = null
            gestureSessionId = null
            cursorDrag.reset()
            return
        }
        val displayCursorPos = state.composition.displayCursor

        val text = SpannableStringBuilder().apply {
            append(composing.substring(0, displayCursorPos))
            val cursorStart = length
            append("▎")
            setSpan(
                ForegroundColorSpan(activeTheme.accentKeyBackgroundColor),
                cursorStart,
                cursorStart + 1,
                Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
            )
            append(composing.substring(displayCursorPos))
        }
        composing.forEachIndexed { index, char ->
            if (char == '\'') {
                val spanStart = if (index < displayCursorPos) index else index + 1
                text.setSpan(
                    ForegroundColorSpan(ColorUtils.setAlphaComponent(activeTheme.keyTextColor, 120)),
                    spanStart,
                    spanStart + 1,
                    Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
                )
            }
        }

        val isT9 = state.currentSchema == CustomConstant.SCHEMA_ZH_T9
        if (isT9 && state.t9LockedCount > 0) {
            val segments = mutableListOf<Pair<Int, Int>>()
            var segStart = 0
            composing.forEachIndexed { index, char ->
                if (char == '\'') {
                    if (index > segStart) {
                        segments.add(segStart to index)
                    }
                    segStart = index + 1
                }
            }
            if (segStart < composing.length) {
                segments.add(segStart to composing.length)
            }

            val effectiveLockedCount = minOf(state.t9LockedCount, segments.size)
            for (k in 0 until effectiveLockedCount) {
                val (start, end) = segments[k]
                fun applyLockedSpan(spanStart: Int, spanEnd: Int) {
                    if (spanStart >= spanEnd) return
                    text.setSpan(UnderlineSpan(), spanStart, spanEnd, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                    text.setSpan(StyleSpan(Typeface.BOLD), spanStart, spanEnd, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                    text.setSpan(
                        ForegroundColorSpan(activeTheme.accentKeyBackgroundColor),
                        spanStart,
                        spanEnd,
                        Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
                    )
                }
                if (end <= displayCursorPos) {
                    applyLockedSpan(start, end)
                } else if (start >= displayCursorPos) {
                    applyLockedSpan(start + 1, end + 1)
                } else {
                    applyLockedSpan(start, displayCursorPos)
                    applyLockedSpan(displayCursorPos + 1, end + 1)
                }
            }
        }

        composingView.text = text
        keepComposingCursorVisible(displayCursorPos, scrollGeneration)
    }

    fun clearSynchronous() {
        composingScrollGeneration++
        composingView.text = ""
        composingView.scrollTo(0, 0)
        updateVisibility(isComposing = false, usesHandwritingLayout = false)
        renderedState = EngineState()
        lastDispatchedRawCursor = null
        gestureRevision = null
        gestureSessionId = null
    }

    fun updateVisibility(isComposing: Boolean, usesHandwritingLayout: Boolean) {
        val targetVisibility = if (usesHandwritingLayout || !isComposing) View.GONE else View.VISIBLE
        if (chip.visibility != targetVisibility) {
            chip.visibility = targetVisibility
        }
    }

    private fun keepComposingCursorVisible(displayCursorPos: Int, scrollGeneration: Long) {
        composingView.post {
            if (scrollGeneration != composingScrollGeneration || chip.visibility != View.VISIBLE) return@post
            val layout = composingView.layout ?: return@post
            val availableWidth = composingView.width - composingView.totalPaddingLeft - composingView.totalPaddingRight
            if (availableWidth <= 0) return@post
            val cursorX = try {
                layout.getPrimaryHorizontal(displayCursorPos.coerceIn(0, layout.text.length)).toInt()
            } catch (_: IndexOutOfBoundsException) {
                return@post
            }
            val currentLeft = composingView.scrollX
            val currentRight = currentLeft + availableWidth
            val padding = context.dp(8)
            val targetLeft = when {
                cursorX < currentLeft + padding -> (cursorX - padding).coerceAtLeast(0)
                cursorX > currentRight - padding -> cursorX - availableWidth + padding
                else -> return@post
            }
            composingView.scrollTo(targetLeft.coerceAtLeast(0), 0)
        }
    }

    private fun updateCursorFromTouch(textView: TextView, touchX: Float) {
        val layout = textView.layout ?: return
        val state = renderedState
        if (!matchesGesture()) return
        val rawTarget = PreeditCursorUtils.findNearestRawIndex(
            layout = layout,
            touchX = touchX - textView.totalPaddingLeft + textView.scrollX,
            composition = state.composition,
        ) ?: return
        dispatchCursor(rawTarget)
    }

    private fun matchesGesture(): Boolean =
        gestureRevision == renderedState.composition.revision && gestureSessionId == renderedState.sessionId

    private fun dispatchCursor(rawTarget: Int): Boolean {
        if (!matchesGesture()) return false
        val state = renderedState
        if (rawTarget == (lastDispatchedRawCursor ?: state.composition.rawCursor)) return true
        val accepted = EnginePipeline.send(EngineAction.MoveCompositionCursor(
            targetIndex = rawTarget,
            expectedRevision = state.composition.revision,
            expectedSessionId = state.sessionId,
        ))
        if (accepted) {
            lastDispatchedRawCursor = rawTarget
            DevicesUtils.tryVibrate(composingView)
        }
        return accepted
    }

    private companion object {
        const val CURSOR_DRAG_STEP_DP = 12
    }
}
