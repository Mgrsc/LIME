package org.bitfennec.lime.adapter

import android.os.SystemClock
import android.view.MotionEvent
import android.view.View

internal fun View.cancelCandidateGesture() {
    cancelPendingInputEvents()
    cancelLongPress()
    val now = SystemClock.uptimeMillis()
    val event = MotionEvent.obtain(now, now, MotionEvent.ACTION_CANCEL, 0f, 0f, 0)
    try {
        dispatchTouchEvent(event)
    } finally {
        event.recycle()
    }
}
