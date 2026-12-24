package com.manualcam.messages

import android.animation.ValueAnimator
import android.app.Activity
import android.graphics.Rect
import android.graphics.drawable.ColorDrawable
import android.view.MotionEvent
import android.view.SurfaceView
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import android.view.animation.PathInterpolator
import android.widget.ScrollView
import kotlin.math.abs

/**
 * Windows Phone motion: turnstile page changes, pivot slides, tilt on press, feathered lists
 * and rising sheets. All short and quick to settle; off when the phone's
 * animations are turned off.
 */
object Motion {
    /** Fast start, long soft landing: the Windows Phone ease. */
    val EASE = PathInterpolator(0.1f, 0.9f, 0.2f, 1f)
    private val EASE_IN = PathInterpolator(0.4f, 0f, 1f, 1f)
    private val EASE_IN_OUT = PathInterpolator(0.4f, 0f, 0.2f, 1f)

    fun enabled(): Boolean = Metro.on && ValueAnimator.areAnimatorsEnabled()

    private fun page(a: Activity): View? =
        (a.findViewById<ViewGroup>(android.R.id.content))?.getChildAt(0)

    private fun prepare(v: View) {
        v.cameraDistance = 9000f * v.resources.displayMetrics.density
        v.pivotX = 0f
        v.pivotY = v.height / 2f
    }

    /** The page swings away on its left edge, then [then] runs. [back]: swing the other way. */
    fun turnstileOut(a: Activity, back: Boolean = false, then: () -> Unit) {
        val v = page(a)
        if (v == null || !enabled()) { then(); return }
        prepare(v)
        v.animate().cancel()
        v.animate().withLayer().rotationY(if (back) 80f else -80f).alpha(0f)
            .setDuration(170).setInterpolator(EASE_IN)
            .withEndAction { then() }.start()
    }

    /** The page swings in on its left edge. [back]: coming back to a page that swung away. */
    fun turnstileIn(a: Activity, back: Boolean = false) {
        val v = page(a) ?: return
        if (!enabled()) { v.rotationY = 0f; v.alpha = 1f; return }
        v.alpha = 0f
        v.post {
            prepare(v)
            v.rotationY = if (back) -80f else 80f
            v.animate().cancel()
            v.animate().withLayer().rotationY(0f).alpha(1f).setDuration(320).setInterpolator(EASE).start()
        }
    }

    /** Pivot change: [views] slide in from the side the new mode sits on, one beat apart. */
    fun slideIn(views: List<View>, fromRight: Boolean) {
        if (!enabled()) return
        val d = views.firstOrNull()?.resources?.displayMetrics?.density ?: return
        views.forEachIndexed { i, v ->
            if (v.visibility != View.VISIBLE) return@forEachIndexed
            v.animate().cancel()
            v.translationX = (if (fromRight) 1 else -1) * (if (i == 0) 36f else 60f) * d
            v.alpha = if (i == 0) 0.4f else 0f
            v.animate().withLayer().translationX(0f).alpha(1f).setStartDelay(i * 40L)
                .setDuration(300).setInterpolator(EASE).start()
        }
    }

    /** List rows swing in one after another. */
    fun feather(list: ViewGroup) {
        if (!enabled()) return
        val d = list.resources.displayMetrics.density
        for (i in 0 until list.childCount) {
            val v = list.getChildAt(i)
            if (i > 14) break
            v.cameraDistance = 9000f * d
            v.pivotX = 0f
            v.rotationY = -70f
            v.alpha = 0f
            v.animate().withLayer().rotationY(0f).alpha(1f).setStartDelay(i * 28L)
                .setDuration(340).setInterpolator(EASE).start()
        }
    }

    /** The dial rises from under the tiles. */
    fun rise(v: View) {
        if (!enabled()) return
        v.animate().cancel()
        v.translationY = 36f * v.resources.displayMetrics.density
        v.alpha = 0f
        v.animate().withLayer().translationY(0f).alpha(1f).setStartDelay(0).setDuration(280).setInterpolator(EASE).start()
    }

    /** Fills a tile with the accent colour. */
    fun fill(v: View, color: Int) {
        if (!enabled()) { v.background = ColorDrawable(color); return }
        val bg = ColorDrawable(color).apply { alpha = 0 }
        v.background = bg
        ValueAnimator.ofInt(0, 255).apply {
            duration = 160
            addUpdateListener { bg.alpha = it.animatedValue as Int }
            start()
        }
    }

    /** Tilt on press: the pressed tile or button tips toward the finger, then springs back. */
    class Tilt {
        private var target: View? = null

        fun onTouch(root: View, ev: MotionEvent) {
            if (!enabled()) return
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    target = find(root, ev.rawX.toInt(), ev.rawY.toInt())
                    target?.let { press(it, ev.rawX, ev.rawY) }
                }
                MotionEvent.ACTION_MOVE -> target?.let { v ->
                    val r = Rect()
                    if (!v.getGlobalVisibleRect(r) || !r.contains(ev.rawX.toInt(), ev.rawY.toInt())) { release(v); target = null }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> {
                    target?.let { release(it) }
                    target = null
                }
            }
        }

        private fun excluded(v: View) = v is TextureView || v is SurfaceView || v is android.widget.AbsListView ||
            v is ScrollView

        private fun find(v: View, x: Int, y: Int): View? {
            if (!v.isShown) return null
            val r = Rect()
            if (!v.getGlobalVisibleRect(r) || !r.contains(x, y)) return null
            if (v is ViewGroup) for (i in v.childCount - 1 downTo 0) find(v.getChildAt(i), x, y)?.let { return it }
            return if (v.isClickable && v.isEnabled && !excluded(v)) v else null
        }

        private fun press(v: View, x: Float, y: Float) {
            val loc = IntArray(2); v.getLocationOnScreen(loc)
            val w = v.width.coerceAtLeast(1); val h = v.height.coerceAtLeast(1)
            val dx = ((x - loc[0]) / w - 0.5f) * 2f
            val dy = ((y - loc[1]) / h - 0.5f) * 2f
            val wide = w > 200 * v.resources.displayMetrics.density
            val max = if (wide) 3f else 10f
            v.cameraDistance = 6000f * v.resources.displayMetrics.density
            v.pivotX = w / 2f; v.pivotY = h / 2f
            v.animate().cancel()
            v.animate().rotationY(dx * max).rotationX(-dy * max)
                .scaleX(if (wide) 0.99f else 0.96f).scaleY(if (wide) 0.99f else 0.96f)
                .setStartDelay(0).setDuration(90).setInterpolator(EASE).start()
        }

        private fun release(v: View) {
            v.animate().cancel()
            v.animate().rotationX(0f).rotationY(0f).scaleX(1f).scaleY(1f)
                .setStartDelay(0).setDuration(200).setInterpolator(EASE).start()
        }

        @Suppress("unused") private fun near(a: Float, b: Float) = abs(a - b) < 0.5f
    }
}
