package com.moa.schedulehub

import android.annotation.SuppressLint
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import androidx.recyclerview.widget.RecyclerView
import kotlin.math.abs

class TabSwipe(
    view: View,
    private val onSwipe: (toNext: Boolean) -> Unit,
) : RecyclerView.OnItemTouchListener, View.OnTouchListener {
    private val slop = ViewConfiguration.get(view.context).scaledTouchSlop
    private val minDistance = 56 * view.resources.displayMetrics.density
    private var downX = 0f
    private var downY = 0f
    private var horizontal = false

    private fun track(view: View, e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = e.rawX
                downY = e.rawY
                horizontal = false
            }
            MotionEvent.ACTION_MOVE -> if (!horizontal) {
                val dx = e.rawX - downX
                val dy = e.rawY - downY
                if (abs(dx) > slop * 2 && abs(dx) > abs(dy) * 1.5f) {
                    horizontal = true
                    view.parent?.requestDisallowInterceptTouchEvent(true)
                }
            }
            MotionEvent.ACTION_UP -> {
                val dx = e.rawX - downX
                if (horizontal && abs(dx) >= minDistance) onSwipe(dx < 0)
                horizontal = false
            }
            MotionEvent.ACTION_CANCEL -> horizontal = false
        }
        return horizontal
    }

    override fun onInterceptTouchEvent(rv: RecyclerView, e: MotionEvent): Boolean = track(rv, e)
    override fun onTouchEvent(rv: RecyclerView, e: MotionEvent) { track(rv, e) }
    override fun onRequestDisallowInterceptTouchEvent(disallowIntercept: Boolean) = Unit

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouch(v: View, e: MotionEvent): Boolean {
        track(v, e)
        return true
    }
}
