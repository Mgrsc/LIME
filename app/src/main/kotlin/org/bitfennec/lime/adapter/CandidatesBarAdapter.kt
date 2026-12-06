package org.bitfennec.lime.adapter

import android.content.Context
import android.text.Layout
import android.text.TextPaint
import android.util.TypedValue
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.emoji2.widget.EmojiTextView
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.RecyclerView
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.RippleDrawable
import androidx.core.graphics.ColorUtils
import org.bitfennec.lime.utils.DevicesUtils.dip2px
import org.bitfennec.lime.utils.LimeTypefaces
import org.bitfennec.lime.R
import org.bitfennec.lime.candidate.CandidateText
import org.bitfennec.lime.data.theme.Theme
import org.bitfennec.lime.data.theme.ThemeManager.activeTheme
import org.bitfennec.lime.keyboard.KeyboardManager
import org.bitfennec.lime.keyboard.container.HandwritingContainer
import org.bitfennec.lime.manager.InputModeSwitcher
import org.bitfennec.lime.core.CandidateListItem
import org.bitfennec.lime.environment.ImeEnvironment
import org.bitfennec.lime.inputmethod.PhysicalKeyboardController
import org.bitfennec.lime.inputmethod.calc.CalcResult.Companion.COMMENT_ERROR
import kotlin.math.ceil

/**
 * Adapter for candidate bar items (supports DiffUtil incremental updates).
 */
class CandidatesBarAdapter(context: Context?) :
    RecyclerView.Adapter<CandidatesBarAdapter.SymbolHolder>() {
    private val selectionPayload = Any()
    private val inflater: LayoutInflater = LayoutInflater.from(context)
    private val candidateText = CandidateText(inflater.context.resources)
    private var mOnItemClickListener: ((View, Int, CandidateListItem) -> Unit)? = null
    private var mOnItemLongClickListener: ((View, Int, CandidateListItem) -> Unit)? = null
    private var mActiveCandNo: Int = 0
    private var pageIndexStart: Int = -1
    private var mCandidatesList: List<CandidateListItem> = emptyList()
    var previewTheme: Theme? = null
    private val theme: Theme get() = previewTheme ?: activeTheme
    var previewCandidates: List<CandidateListItem>? = null
        set(value) {
            val oldCount = itemCount
            field = value?.toList()
            if (oldCount > 0) notifyItemRangeRemoved(0, oldCount)
            if (itemCount > 0) notifyItemRangeInserted(0, itemCount)
        }

    fun setOnItemClickListener(onItemClickListener: ((View, Int, CandidateListItem) -> Unit)?) {
        mOnItemClickListener = onItemClickListener
    }

    fun setOnItemLongClickListener(listener: ((View, Int, CandidateListItem) -> Unit)?) {
        mOnItemLongClickListener = listener
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): SymbolHolder {
        val view = inflater.inflate(R.layout.item_recyclerview_candidates_bar, parent, false)
        val holder = SymbolHolder(view)
        view.setOnClickListener { v ->
            val pos = holder.bindingAdapterPosition
            if (pos != RecyclerView.NO_POSITION) {
                val item = holder.boundCandidate
                if (InputModeSwitcher.isNumberSkb && item?.comment == COMMENT_ERROR) {
                    return@setOnClickListener
                }
                item?.let { mOnItemClickListener?.invoke(v, holder.boundPosition, it) }
            }
        }
        view.setOnLongClickListener { v ->
            val pos = holder.bindingAdapterPosition
            if (pos == RecyclerView.NO_POSITION || mOnItemLongClickListener == null) {
                false
            } else {
                val item = holder.boundCandidate
                if (InputModeSwitcher.isNumberSkb && item?.comment == COMMENT_ERROR) {
                    return@setOnLongClickListener false
                }
                item?.let { mOnItemLongClickListener?.invoke(v, holder.boundPosition, it) }
                true
            }
        }
        return holder
    }

    override fun onBindViewHolder(holder: SymbolHolder, position: Int) {
        val list = previewCandidates ?: mCandidatesList
        if (list.isEmpty() || position >= list.size) return
        val cand = list[position]
        if (holder.boundCandidate != cand || holder.boundPosition != position) {
            holder.itemView.cancelCandidateGesture()
        }
        holder.boundCandidate = cand
        holder.boundPosition = position
        val candidateTextSize = ImeEnvironment.candidateTextSizeSp
        bindSelection(holder, position)

        // Display pinyin ruby text in handwriting mode
        val isHandwriting = InputModeSwitcher.isChineseHandWriting || KeyboardManager.instance.currentContainer is HandwritingContainer
        if (isHandwriting && cand.comment.isNotEmpty() && cand.comment != cand.text) {
            val handwritingTextSize = candidateTextSize.coerceAtMost(18f)
            holder.pinyinView.visibility = View.VISIBLE
            holder.pinyinView.text = cand.comment
            holder.pinyinView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            holder.textView.setTextSize(TypedValue.COMPLEX_UNIT_SP, handwritingTextSize)
        } else {
            holder.pinyinView.visibility = View.GONE
            holder.textView.setTextSize(TypedValue.COMPLEX_UNIT_SP, candidateTextSize)
        }

        val displayText = formatDisplayText(position, cand.text)
        holder.textView.text = candidateText.format(displayText, holder.textView.paint)
        val measurementPaint = TextPaint(holder.textView.paint)
        holder.textView.minWidth = ceil(listOf(LimeTypefaces.regular, LimeTypefaces.medium).maxOf { face ->
            measurementPaint.typeface = face
            maxOf(
                Layout.getDesiredWidth(holder.textView.text, measurementPaint),
                Layout.getDesiredWidth(candidateText.format(displayText, measurementPaint), measurementPaint),
            ).toDouble()
        }).toInt() + holder.textView.compoundPaddingLeft + holder.textView.compoundPaddingRight
        holder.itemView.contentDescription = holder.itemView.context.getString(
            R.string.accessibility_candidate_item,
            position + 1,
            cand.text
        )
    }

    override fun onBindViewHolder(holder: SymbolHolder, position: Int, payloads: MutableList<Any>) {
        val cand = (previewCandidates ?: mCandidatesList).getOrNull(position)
        // Supplementary glyph fallback depends on the selected typeface.
        if (payloads.isNotEmpty() && payloads.all { it === selectionPayload } &&
            cand != null && cand.text.none { it in '\uD800'..'\uDBFF' }
        ) {
            bindSelection(holder, position)
        } else {
            onBindViewHolder(holder, position)
        }
    }

    private fun bindSelection(holder: SymbolHolder, position: Int) {
        val cand = (previewCandidates ?: mCandidatesList).getOrNull(position) ?: return
        val isError = InputModeSwitcher.isNumberSkb && cand.comment == COMMENT_ERROR
        val isSelected = !isError && ((mActiveCandNo - 1 == position) || (previewCandidates != null && position == 0) || (mActiveCandNo <= 0 && position == 0))
        val selectedTextColor = if (theme.isDark) {
            ColorUtils.blendARGB(theme.accentKeyBackgroundColor, Color.WHITE, 0.22f)
        } else {
            theme.accentKeyBackgroundColor
        }
        val mainColor = when {
            isError -> ColorUtils.setAlphaComponent(theme.keyTextColor, 110)
            isSelected -> selectedTextColor
            else -> theme.keyTextColor
        }
        holder.textView.setTextColor(mainColor)
        holder.textView.typeface = if (isSelected) {
            LimeTypefaces.medium
        } else {
            LimeTypefaces.regular
        }

        holder.updateBackground(isSelected)

        holder.pinyinView.setTextColor(mainColor)
        holder.pinyinView.alpha = if (isSelected) 1.0f else 0.75f
        holder.itemView.isSelected = isSelected
        holder.itemView.stateDescription = if (isSelected) {
            holder.itemView.context.getString(R.string.accessibility_candidate_selected)
        } else {
            null
        }
    }

    override fun getItemCount(): Int {
        return previewCandidates?.size ?: mCandidatesList.size
    }

    override fun onViewRecycled(holder: SymbolHolder) {
        holder.itemView.cancelCandidateGesture()
        holder.boundCandidate = null
        holder.boundPosition = RecyclerView.NO_POSITION
        super.onViewRecycled(holder)
    }

    /**
     * Updates highlighted candidate.
     */
    fun activeCandidates(activeNo: Int) {
        val oldPosition = (mActiveCandNo - 1).coerceAtLeast(0)
        val newPosition = (activeNo - 1).coerceAtLeast(0)
        mActiveCandNo = activeNo
        if (oldPosition == newPosition) return
        if (oldPosition in 0 until itemCount) notifyItemChanged(oldPosition, selectionPayload)
        if (newPosition in 0 until itemCount) notifyItemChanged(newPosition, selectionPayload)
    }

    /**
     * Incrementally updates candidates; returns true when the caller should reset scrolling.
     */
    fun setCandidates(newList: List<CandidateListItem>, activeNo: Int = 0): Boolean {
        val oldList = mCandidatesList
        val resetScroll = oldList.isEmpty() || newList.size < oldList.size || oldList.indices.any {
            oldList[it].text != newList[it].text || oldList[it].comment != newList[it].comment
        }
        val oldActive = mActiveCandNo
        mActiveCandNo = activeNo

        if (previewCandidates != null) {
            mCandidatesList = ArrayList(newList)
            notifyChanged()
            return resetScroll
        }

        if (oldList == newList) {
            mActiveCandNo = oldActive
            activeCandidates(activeNo)
            return resetScroll
        }
        if (oldActive == activeNo && newList.size > oldList.size &&
            oldList.indices.all { oldList[it] == newList[it] }
        ) {
            mCandidatesList = ArrayList(newList)
            notifyItemRangeInserted(oldList.size, newList.size - oldList.size)
            return resetScroll
        }

        val diffResult = DiffUtil.calculateDiff(object : DiffUtil.Callback() {
            override fun getOldListSize(): Int = oldList.size
            override fun getNewListSize(): Int = newList.size

            override fun areItemsTheSame(oldPos: Int, newPos: Int): Boolean {
                val oldItem = oldList[oldPos]
                val newItem = newList[newPos]
                return oldItem.text == newItem.text && oldItem.comment == newItem.comment
            }

            override fun areContentsTheSame(oldPos: Int, newPos: Int): Boolean {
                val oldItem = oldList[oldPos]
                val newItem = newList[newPos]
                val wasSelected = (oldActive - 1 == oldPos) || (previewCandidates != null && oldPos == 0) || (oldActive <= 0 && oldPos == 0)
                val isSelected = (activeNo - 1 == newPos) || (previewCandidates != null && newPos == 0) || (activeNo <= 0 && newPos == 0)
                return oldItem == newItem && wasSelected == isSelected
            }
        }, false)
        mCandidatesList = ArrayList(newList)
        diffResult.dispatchUpdatesTo(this)
        return resetScroll
    }

    fun setPageIndexStart(start: Int) {
        if (pageIndexStart == start) return
        val previous = pageIndexStart
        pageIndexStart = start
        val count = itemCount
        if (count <= 0) return
        val pageSize = PhysicalKeyboardController.CANDIDATE_PAGE_SIZE
        if (previous >= 0 && previous < count) {
            val prevEnd = minOf(count, previous + pageSize)
            notifyItemRangeChanged(previous, prevEnd - previous)
        }
        if (start >= 0 && start < count) {
            val newEnd = minOf(count, start + pageSize)
            notifyItemRangeChanged(start, newEnd - start)
        }
    }

    private fun formatDisplayText(position: Int, text: String): String {
        val start = pageIndexStart
        if (start < 0) return text
        val end = start + PhysicalKeyboardController.CANDIDATE_PAGE_SIZE
        return if (position in start until end) {
            "${position - start + 1}. $text"
        } else {
            text
        }
    }

    fun notifyChanged() {
        notifyItemRangeChanged(0, itemCount)
    }

    inner class SymbolHolder(private val itemRoot: View) : RecyclerView.ViewHolder(itemRoot) {
        var boundCandidate: CandidateListItem? = null
        var boundPosition: Int = RecyclerView.NO_POSITION
        val pinyinView: TextView = itemRoot.findViewById(R.id.tv_candidate_bar_pinyin)
        val textView: EmojiTextView = itemRoot.findViewById(R.id.gv_candidates_bar_item)
        private val baseBg = GradientDrawable().apply {
            cornerRadius = dip2px(10f).toFloat()
        }
        private val mask = GradientDrawable().apply {
            setColor(Color.WHITE)
            cornerRadius = dip2px(10f).toFloat()
        }

        private val ripple = RippleDrawable(ColorStateList.valueOf(theme.keyPressHighlightColor), baseBg, mask)

        init {
            itemRoot.background = InsetDrawable(ripple, dip2px(3f), dip2px(4.5f), dip2px(3f), dip2px(4.5f))
            textView.includeFontPadding = false
            textView.isFallbackLineSpacing = false
            textView.setPadding(0, dip2px(1.5f), 0, 0)
            pinyinView.includeFontPadding = false
            textView.setTextColor(theme.keyTextColor)
            updateBackground(isSelected = false)
        }

        fun updateBackground(isSelected: Boolean) {
            if (isSelected) {
                baseBg.setColor(ColorUtils.setAlphaComponent(theme.accentKeyBackgroundColor, 32))
                baseBg.setStroke(dip2px(1f).coerceAtLeast(1), ColorUtils.setAlphaComponent(theme.accentKeyBackgroundColor, 64))
            } else {
                baseBg.setColor(Color.TRANSPARENT)
                baseBg.setStroke(0, Color.TRANSPARENT)
            }
            ripple.setColor(ColorStateList.valueOf(theme.keyPressHighlightColor))
        }
    }
}
