package com.manualcam.messages

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.StateListDrawable
import android.widget.Switch
import android.widget.TextView
import kotlin.math.roundToInt

/**
 * The Windows Phone 8 look: flat black panels, square tiles, light type, big lowercase
 * headers, round outline buttons, and one accent colour the user picks.
 */
object Metro {
    /** The Windows Phone accent colours. */
    val ACCENTS: List<Pair<String, Int>> = listOf(
        "lime" to 0xFFA4C400.toInt(), "green" to 0xFF60A917.toInt(), "emerald" to 0xFF008A00.toInt(),
        "teal" to 0xFF00ABA9.toInt(), "cyan" to 0xFF1BA1E2.toInt(), "cobalt" to 0xFF0050EF.toInt(),
        "indigo" to 0xFF6A00FF.toInt(), "violet" to 0xFFAA00FF.toInt(), "pink" to 0xFFF472D0.toInt(),
        "magenta" to 0xFFD80073.toInt(), "crimson" to 0xFFA20025.toInt(), "red" to 0xFFE51400.toInt(),
        "orange" to 0xFFFA6800.toInt(), "amber" to 0xFFF0A30A.toInt(), "yellow" to 0xFFE3C800.toInt(),
        "brown" to 0xFF825A2C.toInt(), "olive" to 0xFF6D8764.toInt(), "steel" to 0xFF647687.toInt(),
        "mauve" to 0xFF76608A.toInt(), "taupe" to 0xFF87794E.toInt()
    )
    const val DEFAULT_ACCENT = 0xFF008A00.toInt()   // emerald

    /** The look is on for the whole app. */
    const val on = true

    var accent: Int = DEFAULT_ACCENT
        private set

    fun load(ctx: Context) { accent = Prefs(ctx).accent }

    fun accentName(c: Int = accent): String = ACCENTS.firstOrNull { it.second == c }?.first ?: "custom"

    /** Panel fill over the camera picture. */
    const val PANEL = 0x99000000.toInt()
    /** App bar / solid surface. */
    const val BAR = 0xFF1F1F1F.toInt()

    val light: Typeface get() = Typeface.create("sans-serif-light", Typeface.NORMAL)
    val regular: Typeface get() = Typeface.create("sans-serif", Typeface.NORMAL)
    val semibold: Typeface get() = Typeface.create("sans-serif-medium", Typeface.NORMAL)

    fun accentBg(): Drawable = ColorDrawable(accent)

    /** A rectangle with a white 2dp outline (Windows Phone buttons). */
    fun outline(ctx: Context, color: Int = Color.WHITE): Drawable = GradientDrawable().apply {
        setStroke(dp(ctx, 2), color); setColor(Color.TRANSPARENT)
    }

    /** Big lowercase header, like a Windows Phone page title. */
    fun header(tv: TextView, sp: Float = 40f) {
        tv.text = tv.text.toString().lowercase()
        tv.textSize = sp
        tv.typeface = light
        tv.letterSpacing = -0.02f
        tv.setTextColor(Color.WHITE)
    }

    /** Small caps app title above a header. */
    fun caption(tv: TextView) {
        tv.text = tv.text.toString().uppercase()
        tv.textSize = 12f
        tv.typeface = semibold
        tv.letterSpacing = 0.06f
    }

    /** Windows Phone toggle: a rectangle with a solid block that slides; accent when on. */
    fun styleSwitch(sw: Switch) {
        val ctx = sw.context
        val w = dp(ctx, 58); val h = dp(ctx, 26); val stroke = dp(ctx, 2)
        val trackOn = GradientDrawable().apply { setColor(accent); setStroke(stroke, accent); setSize(w, h) }
        val trackOff = GradientDrawable().apply { setColor(Color.TRANSPARENT); setStroke(stroke, Color.WHITE); setSize(w, h) }
        sw.trackDrawable = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_checked), trackOn)
            addState(intArrayOf(), trackOff)
        }
        val thumb = GradientDrawable().apply { setColor(Color.WHITE); setSize(dp(ctx, 20), h) }
        sw.thumbDrawable = InsetDrawable(thumb, stroke * 2, stroke * 2, stroke * 2, stroke * 2)
        sw.thumbTintList = null
        sw.trackTintList = null
        sw.showText = false
    }

    fun accentList(): ColorStateList = ColorStateList.valueOf(accent)

    fun dp(ctx: Context, v: Int) = (v * ctx.resources.displayMetrics.density).roundToInt()
}
