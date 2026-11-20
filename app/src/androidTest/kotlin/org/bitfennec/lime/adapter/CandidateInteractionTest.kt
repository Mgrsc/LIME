package org.bitfennec.lime.adapter

import android.content.res.Configuration
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.FrameLayout
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.bitfennec.lime.R
import org.bitfennec.lime.application.Launcher
import org.bitfennec.lime.core.CandidateIdentity
import org.bitfennec.lime.core.CandidateListItem
import org.bitfennec.lime.environment.ImeEnvironment
import org.bitfennec.lime.prefs.AppPrefs
import org.bitfennec.lime.ui.setup.SetupActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CandidateInteractionTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Test
    fun barTargetsAndPositionsRemainStableAcrossHighlightChanges() {
        instrumentation.runOnMainSync {
            try {
                for (fontScale in listOf(1f, 1.3f, 2f)) {
                    val configuration = Configuration(instrumentation.targetContext.resources.configuration).apply {
                        this.fontScale = fontScale
                    }
                    val context = instrumentation.targetContext.createConfigurationContext(configuration)
                    ImeEnvironment.initData(context)
                    for (widthDp in listOf(320, 390, 720)) {
                        val density = context.resources.displayMetrics.density
                        val adapter = CandidatesBarAdapter(context)
                        adapter.setCandidates(listOf(item("\u6765\u5f62\u5bb9"), item("\u674e\u5c0f\u67d4"), item("Wide italic fj")))
                        val recycler = RecyclerView(context).apply {
                            layoutManager = LinearLayoutManager(context, RecyclerView.HORIZONTAL, false)
                            this.adapter = adapter
                        }
                        val height = ImeEnvironment.candidateRowHeight
                        val width = (widthDp * density).toInt()
                        fun layout() {
                            recycler.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
                            recycler.layout(0, 0, width, height)
                        }
                        layout()
                        val target = checkNotNull(recycler.findViewHolderForAdapterPosition(1)).itemView
                        val targetWidth = context.resources.getDimensionPixelSize(R.dimen.candidate_touch_target)
                        assertTrue(target.width >= targetWidth && target.height >= targetWidth)
                        if (fontScale <= 1.3f) assertTrue(target.right <= recycler.width)
                        val before = (0..1).map { index ->
                            checkNotNull(recycler.findViewHolderForAdapterPosition(index)).itemView.let { it.left to it.width }
                        }
                        adapter.activeCandidates(2)
                        layout()
                        val after = (0..1).map { index ->
                            checkNotNull(recycler.findViewHolderForAdapterPosition(index)).itemView.let { it.left to it.width }
                        }
                        assertEquals(before, after)
                        recycler.adapter = null
                    }
                    val adapter = CandidatesBarAdapter(context)
                    adapter.setCandidates(listOf(item("\uD83D\uDC69\u200D\uD83D\uDCBB\uD83C\uDDE8\uD83C\uDDF3"), item("\uD840\uDC00\uD881\uDF50")))
                    val recycler = RecyclerView(context).apply {
                        layoutManager = LinearLayoutManager(context, RecyclerView.HORIZONTAL, false)
                        this.adapter = adapter
                    }
                    val width = (720 * context.resources.displayMetrics.density).toInt()
                    fun layout() {
                        recycler.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                            View.MeasureSpec.makeMeasureSpec(ImeEnvironment.candidateRowHeight, View.MeasureSpec.EXACTLY))
                        recycler.layout(0, 0, width, ImeEnvironment.candidateRowHeight)
                    }
                    layout()
                    val before = (0..1).map { checkNotNull(recycler.findViewHolderForAdapterPosition(it)).itemView.width }
                    adapter.activeCandidates(2)
                    layout()
                    assertEquals(before, (0..1).map { checkNotNull(recycler.findViewHolderForAdapterPosition(it)).itemView.width })
                    recycler.adapter = null
                }
            } finally {
                ImeEnvironment.initData(Launcher.instance.context)
            }
        }
    }

    @Test
    fun candidateRowsReserveTheirFullTouchHeight() {
        instrumentation.runOnMainSync {
            val target = instrumentation.targetContext.resources.getDimensionPixelSize(R.dimen.candidate_touch_target)
            assertTrue(ImeEnvironment.candidateRowHeight >= target)
            assertTrue(ImeEnvironment.hardwareCandidatesRowHeight >= target)
            assertTrue(ImeEnvironment.heightForCandidatesArea >= ImeEnvironment.candidateRowHeight + ImeEnvironment.heightForcomposingHeader)
            assertTrue(ImeEnvironment.hardwareCandidatesAreaHeight >= ImeEnvironment.hardwareCandidatesRowHeight + ImeEnvironment.heightForcomposing)
        }
    }

    @Test
    fun rebindCancelsPendingBarTouchAndKeepsAccessibleLongClick() = verifyRebinding(false)

    @Test
    fun rebindCancelsPendingExpandedTouchAndKeepsAccessibleLongClick() = verifyRebinding(true)

    private fun verifyRebinding(expanded: Boolean) {
        val preference = AppPrefs.getInstance().internal.privacyPolicySure
        val previous = preference.getValue()
        try {
            ActivityScenario.launch(SetupActivity::class.java).use { scenario ->
                lateinit var recycler: RecyclerView
                lateinit var holder: RecyclerView.ViewHolder
                lateinit var update: (CandidateListItem) -> Unit
                val clicks = mutableListOf<CandidateListItem>()
                val longClicks = mutableListOf<CandidateListItem>()
                val initial = item("\u674e\u5c0f\u67d4", 1)
                val replacement = item(initial.text, 2)
                scenario.onActivity { activity ->
                    recycler = RecyclerView(activity).apply {
                        layoutManager = LinearLayoutManager(activity, RecyclerView.HORIZONTAL, false)
                        itemAnimator = null
                    }
                    if (expanded) {
                        val adapter = CandidatesAdapter(activity)
                        adapter.setOnItemClickListener { _, _, candidate -> clicks += candidate }
                        adapter.setOnItemLongClickListener { _, _, candidate -> longClicks += candidate }
                        adapter.setCandidates(listOf(initial))
                        recycler.adapter = adapter
                        update = { candidate ->
                            adapter.setCandidates(listOf(candidate))
                            adapter.onBindViewHolder(holder as CandidatesAdapter.SymbolHolder, 0)
                        }
                    } else {
                        val adapter = CandidatesBarAdapter(activity)
                        adapter.setOnItemClickListener { _, _, candidate -> clicks += candidate }
                        adapter.setOnItemLongClickListener { _, _, candidate -> longClicks += candidate }
                        adapter.setCandidates(listOf(initial))
                        recycler.adapter = adapter
                        update = { candidate ->
                            adapter.setCandidates(listOf(candidate))
                            adapter.onBindViewHolder(holder as CandidatesBarAdapter.SymbolHolder, 0)
                        }
                    }
                    val density = activity.resources.displayMetrics.density
                    activity.addContentView(recycler, FrameLayout.LayoutParams((320 * density).toInt(), (96 * density).toInt()))
                }
                instrumentation.waitForIdleSync()
                scenario.onActivity {
                    holder = checkNotNull(recycler.findViewHolderForAdapterPosition(0))
                    touch(holder.itemView, MotionEvent.ACTION_DOWN)
                    update(replacement)
                    touch(holder.itemView, MotionEvent.ACTION_UP)
                }
                instrumentation.waitForIdleSync()
                assertTrue(clicks.isEmpty())
                scenario.onActivity {
                    holder = checkNotNull(recycler.findViewHolderForAdapterPosition(0))
                    val view = holder.itemView
                    val target = view.resources.getDimensionPixelSize(R.dimen.candidate_touch_target)
                    assertTrue(view.width >= target && view.height >= target)
                    touch(view, MotionEvent.ACTION_DOWN)
                    touch(view, MotionEvent.ACTION_UP)
                }
                instrumentation.waitForIdleSync()
                assertEquals(listOf(replacement), clicks)
                scenario.onActivity {
                    val view = holder.itemView
                    val info = view.createAccessibilityNodeInfo()
                    assertTrue(info.actionList.contains(AccessibilityNodeInfo.AccessibilityAction.ACTION_LONG_CLICK))
                    assertTrue(view.performAccessibilityAction(AccessibilityNodeInfo.ACTION_LONG_CLICK, null))
                }
                assertEquals(listOf(replacement), longClicks)
            }
        } finally {
            preference.setValue(previous)
        }
    }

    private fun touch(view: View, action: Int) {
        val now = SystemClock.uptimeMillis()
        val event = MotionEvent.obtain(now, now, action, view.width / 2f, view.height / 2f, 0)
        try {
            view.dispatchTouchEvent(event)
        } finally {
            event.recycle()
        }
    }

    private fun item(text: String, revision: Long = 1) =
        CandidateListItem("", text, CandidateIdentity(1, revision, 0))
}
