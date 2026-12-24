package com.manualcam.messages

import android.content.Context
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.FrameLayout
import kotlin.math.abs

/** A view as tall as it is wide (speed dial tiles, jump-list letters). */
open class Square(ctx: Context) : FrameLayout(ctx) {
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) =
        super.onMeasure(widthMeasureSpec, widthMeasureSpec)
}

/**
 * Holds the current page and lets you swipe sideways to the next one: the page follows the finger,
 * then settles, or hands over to the next page past 70dp. Pulls at the ends only a little.
 */
class SwipeFrame(ctx: Context) : FrameLayout(ctx) {
    var canPrev: () -> Boolean = { false }
    var canNext: () -> Boolean = { false }
    var onSwipe: (Int) -> Unit = {}

    private val slop = ViewConfiguration.get(ctx).scaledTouchSlop
    private var sx = 0f
    private var sy = 0f
    private var tracking = false
    private var dragging = false

    private fun page(): View? = getChildAt(0)

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> { sx = ev.x; sy = ev.y; tracking = true; dragging = false }
            MotionEvent.ACTION_MOVE -> if (tracking && !dragging) {
                val dx = ev.x - sx; val dy = ev.y - sy
                if (abs(dy) > slop && abs(dy) > abs(dx)) tracking = false
                else if (abs(dx) > context.dp(12) && abs(dx) > abs(dy) * 1.3f) {
                    dragging = true
                    parent?.requestDisallowInterceptTouchEvent(true)
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> tracking = false
        }
        return dragging
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        val p = page() ?: return false
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> { sx = ev.x; sy = ev.y; tracking = true }
            MotionEvent.ACTION_MOVE -> {
                val dx = ev.x - sx
                if (!dragging && abs(dx) > context.dp(12)) dragging = true
                if (dragging) {
                    val edge = (dx > 0 && !canPrev()) || (dx < 0 && !canNext())
                    val t = if (edge) dx * 0.25f else dx
                    p.translationX = t
                    p.alpha = maxOf(0.35f, 1f - abs(t) / context.dp(420))
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (dragging) {
                    val d = p.translationX
                    val limit = context.dp(70)
                    when {
                        d < -limit && canNext() -> onSwipe(1)
                        d > limit && canPrev() -> onSwipe(-1)
                        else -> p.animate().translationX(0f).alpha(1f).setDuration(240).setInterpolator(Motion.EASE).start()
                    }
                }
                dragging = false; tracking = false
            }
        }
        return true
    }
}
