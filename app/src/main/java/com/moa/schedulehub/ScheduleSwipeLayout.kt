package com.moa.schedulehub

import android.content.Context
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.widget.LinearLayout

class ScheduleSwipeLayout @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : LinearLayout(context, attrs, defStyleAttr) {
    var isListScrolledAt: (rawX: Float, rawY: Float) -> Boolean = { _, _ -> false }
    var isCalendarCollapsed: () -> Boolean = { false }
    var isOnHandle: (rawX: Float, rawY: Float) -> Boolean = { _, _ -> false }
    var onDragStart: (() -> Unit)? = null
    var onDragBy: ((deltaY: Float) -> Unit)? = null
    var onDragEnd: (() -> Unit)? = null

    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private var downX = 0f
    private var downY = 0f
    private var lastY = 0f
    private var listAtTop = true
    private var onHandle = false
    private var decided = false
    private var gesture = ScheduleGesture.NONE

    init {
        orientation = VERTICAL
    }

    override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
        track(event)
        return decided && gesture != ScheduleGesture.NONE
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        track(event)
        return true
    }

    private fun track(event: MotionEvent) {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.rawX
                downY = event.rawY
                lastY = event.rawY
                decided = false
                gesture = ScheduleGesture.NONE
                listAtTop = !isListScrolledAt(event.rawX, event.rawY)
                onHandle = isOnHandle(event.rawX, event.rawY)
            }
            MotionEvent.ACTION_MOVE -> {
                if (!decided) {
                    val dx = event.rawX - downX
                    val dy = event.rawY - downY
                    val next = scheduleGestureFor(dx, dy, touchSlop, listAtTop, isCalendarCollapsed(), onHandle)
                    val beyondSlop = kotlin.math.abs(dx) > touchSlop || kotlin.math.abs(dy) > touchSlop
                    if (!beyondSlop) return
                    decided = true
                    gesture = next
                    if (gesture != ScheduleGesture.NONE) parent?.requestDisallowInterceptTouchEvent(true)
                    if (gesture == ScheduleGesture.CALENDAR) onDragStart?.invoke()
                    lastY = event.rawY
                } else if (gesture == ScheduleGesture.CALENDAR) {
                    onDragBy?.invoke(event.rawY - lastY)
                    lastY = event.rawY
                }
            }
            MotionEvent.ACTION_UP -> {
                when (gesture) {
                    ScheduleGesture.CALENDAR -> onDragEnd?.invoke()
                    ScheduleGesture.NONE -> Unit
                }
                reset()
            }
            MotionEvent.ACTION_CANCEL -> {
                if (gesture == ScheduleGesture.CALENDAR) onDragEnd?.invoke()
                reset()
            }
        }
    }

    private fun reset() {
        if (gesture != ScheduleGesture.NONE) parent?.requestDisallowInterceptTouchEvent(false)
        decided = false
        gesture = ScheduleGesture.NONE
    }
}
