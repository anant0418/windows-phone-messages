package com.manualcam.messages

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout

const val MISSED_RED = 0xFFFF6B5B.toInt()
const val GREY = 0x99FFFFFF.toInt()
const val THEM = 0xFF2B2B2B.toInt()

/** A square avatar: the contact photo, or their colour with the first letter. */
class Avatar(ctx: Context, sizeDp: Int) : FrameLayout(ctx) {
    private val letter = ctx.label("", sizeDp * 0.46f, light = true).apply { gravity = Gravity.CENTER }
    private val photo = ImageView(ctx).apply { scaleType = ImageView.ScaleType.CENTER_CROP }

    init {
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        addView(letter, FrameLayout.LayoutParams(MATCH, MATCH))
        addView(photo, FrameLayout.LayoutParams(MATCH, MATCH))
    }

    fun show(w: Who) {
        setBackgroundColor(Tints.of(w))
        letter.text = w.initial
        Photos.into(context, w.photo, photo)
    }
}

fun Context.icon(res: Int, sizeDp: Int = 24) = ImageView(this).apply {
    setImageResource(res)
    scaleType = ImageView.ScaleType.CENTER
    minimumWidth = dp(sizeDp); minimumHeight = dp(sizeDp)
}

fun Context.roundButton(res: Int, desc: String, sizeDp: Int = 44, onClick: () -> Unit) = FrameLayout(this).apply {
    contentDescription = desc
    isClickable = true; isFocusable = true
    background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setStroke(dp(2), Color.WHITE) }
    addView(icon(res), FrameLayout.LayoutParams(dp(24), dp(24), Gravity.CENTER))
    setOnClickListener { onClick() }
    layoutParams = ViewGroup.MarginLayoutParams(dp(sizeDp), dp(sizeDp))
}

fun Context.flatButton(text: String, fill: Int?, heightDp: Int = 40, sp: Float = 15f, onClick: () -> Unit) =
    LinearLayout(this).apply {
        gravity = Gravity.CENTER
        isClickable = true; isFocusable = true
        contentDescription = text
        background = if (fill != null) ColorDrawable(fill) else Metro.outline(this@flatButton, 0xCCFFFFFF.toInt())
        minimumHeight = dp(heightDp)
        setPadding(dp(14), 0, dp(14), 0)
        addView(label(text, sp).apply { importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO })
        setOnClickListener { onClick() }
    }

fun Context.textRow(text: String, sp: Float = 21f, color: Int = Color.WHITE, onClick: () -> Unit) =
    label(text, sp, light = true, color = color).apply {
        setPadding(dp(18), dp(12), dp(18), dp(12))
        isClickable = true; isFocusable = true
        setOnClickListener { onClick() }
    }

fun Context.captionLabel(text: String, color: Int = Color.WHITE) = label(text.uppercase(), 12f, color = color).apply {
    typeface = Metro.semibold
    letterSpacing = 0.06f
}

fun lp(w: Int, h: Int) = LinearLayout.LayoutParams(w, h)
const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
