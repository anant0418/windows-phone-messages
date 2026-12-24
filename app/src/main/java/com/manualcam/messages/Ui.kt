package com.manualcam.messages

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.graphics.Color
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.ScrollView
import android.widget.TextView
import kotlin.math.roundToInt

fun Context.dp(v: Int) = (v * resources.displayMetrics.density).roundToInt()

/** Keeps content clear of the status bar, navigation bar and camera cutout. */
fun View.padForSystemBars() {
    setOnApplyWindowInsetsListener { v, insets ->
        val b = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
        v.setPadding(b.left, b.top, b.right, b.bottom)
        insets
    }
    requestApplyInsets()
}

fun Context.label(text: String, sp: Float, light: Boolean = false, color: Int = Color.WHITE) = TextView(this).apply {
    this.text = text
    setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
    typeface = if (light) Metro.light else Metro.regular
    setTextColor(color)
    includeFontPadding = false
}

/** The 20 Windows Phone accents as tiles; [onPick] gets the colour. */
fun Activity.pickAccent(onPick: (Int) -> Unit) {
    val grid = GridLayout(this).apply { columnCount = 4; setPadding(dp(16), dp(8), dp(16), dp(8)) }
    var dialog: AlertDialog? = null
    for ((name, color) in Metro.ACCENTS) {
        val tile = FrameLayout(this).apply {
            setBackgroundColor(color)
            contentDescription = name
            isClickable = true
            foreground = if (color == Metro.accent) Metro.outline(this@pickAccent) else null
            setOnClickListener { dialog?.dismiss(); onPick(color) }
            addView(label(name, 11f).apply { setPadding(dp(5), 0, dp(4), dp(3)) },
                FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.START))
        }
        grid.addView(tile, GridLayout.LayoutParams().apply { width = dp(64); height = dp(64); setMargins(dp(4), dp(4), dp(4), dp(4)) })
    }
    dialog = AlertDialog.Builder(this)
        .setTitle("accent colour")
        .setView(ScrollView(this).apply { addView(grid) })
        .setNegativeButton("cancel", null)
        .show()
    dialog?.getButton(AlertDialog.BUTTON_NEGATIVE)?.setTextColor(Metro.accent)
}
