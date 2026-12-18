package com.cec.bleremote

/* Ui.kt - the look of CEC Remote: one dark theme, cards, pill buttons, chips, list rows. Plain views only (no AndroidX). */

import android.app.AlertDialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*

object C {
    val BG = Color.rgb(9, 12, 18)
    val BAR = Color.rgb(14, 18, 27)
    val CARD = Color.rgb(19, 25, 37)
    val CARD2 = Color.rgb(27, 35, 51)
    val LINE = Color.rgb(38, 49, 69)
    val TEXT = Color.rgb(233, 238, 246)
    val SUB = Color.rgb(139, 152, 174)
    val DIM = Color.rgb(88, 100, 122)
    val ACC = Color.rgb(77, 163, 255)
    val ACC_DK = Color.rgb(24, 58, 102)
    val AMBER = Color.rgb(255, 181, 71)
    val GREEN = Color.rgb(61, 220, 132)
    val RED = Color.rgb(255, 93, 93)
}

class Ui(val ctx: Context) {
    private val d = ctx.resources.displayMetrics.density
    fun dp(v: Int) = (v * d + 0.5f).toInt()
    fun dpf(v: Float) = v * d

    fun round(col: Int, r: Int, stroke: Int = 0, strokeW: Int = 1) = GradientDrawable().apply {
        setColor(col); cornerRadius = dpf(r.toFloat()); if (stroke != 0) setStroke(dp(strokeW), stroke)
    }
    fun ripple(bg: GradientDrawable) = RippleDrawable(ColorStateList.valueOf(Color.argb(60, 255, 255, 255)), bg, null)

    fun text(s: CharSequence = "", size: Float = 14f, col: Int = C.TEXT, bold: Boolean = false) = TextView(ctx).apply {
        text = s; textSize = size; setTextColor(col); if (bold) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        includeFontPadding = true
    }
    fun mono(s: CharSequence = "", size: Float = 14f, col: Int = C.TEXT) = TextView(ctx).apply {
        text = s; textSize = size; setTextColor(col); typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
    }
    fun title(s: String) = text(s, 20f, C.TEXT, true).apply { setPadding(dp(4), dp(6), dp(4), dp(10)) }
    fun section(s: String) = text(s.uppercase(), 11.5f, C.SUB, true).apply { letterSpacing = 0.08f; setPadding(dp(6), dp(14), dp(6), dp(6)) }

    fun col(pad: Int = 0) = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(pad), dp(pad), dp(pad), dp(pad)) }
    fun row(pad: Int = 0) = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(pad), dp(pad), dp(pad), dp(pad)) }
    fun card(pad: Int = 14) = col(pad).apply { background = round(C.CARD, 16, C.LINE) }
    fun lp(w: Int = ViewGroup.LayoutParams.MATCH_PARENT, h: Int = ViewGroup.LayoutParams.WRAP_CONTENT, weight: Float = 0f, top: Int = 0, bottom: Int = 0, side: Int = 0) =
        LinearLayout.LayoutParams(w, h, weight).apply { topMargin = dp(top); bottomMargin = dp(bottom); leftMargin = dp(side); rightMargin = dp(side) }
    fun wlp(weight: Float = 1f, side: Int = 3) = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, weight).apply { leftMargin = dp(side); rightMargin = dp(side) }
    fun gap(h: Int) = View(ctx).apply { layoutParams = LinearLayout.LayoutParams(1, dp(h)) }

    enum class B { PRIMARY, GHOST, DANGER, SOFT }
    fun button(s: String, kind: B = B.SOFT, onClick: () -> Unit) = TextView(ctx).apply {
        text = s; textSize = 14f; gravity = Gravity.CENTER; isClickable = true; isFocusable = true
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        setPadding(dp(14), dp(11), dp(14), dp(11)); minHeight = dp(44)
        val (bg, fg, st) = when (kind) {
            B.PRIMARY -> Triple(C.ACC, Color.rgb(4, 16, 32), 0)
            B.GHOST -> Triple(Color.TRANSPARENT, C.ACC, C.LINE)
            B.DANGER -> Triple(Color.rgb(58, 22, 26), C.RED, Color.rgb(96, 38, 44))
            B.SOFT -> Triple(C.CARD2, C.TEXT, C.LINE)
        }
        setTextColor(fg); background = ripple(round(bg, 22, st))
        setOnClickListener { onClick() }
    }
    fun chip(s: String, on: Boolean, onClick: () -> Unit) = TextView(ctx).apply {
        text = s; textSize = 13f; gravity = Gravity.CENTER; isClickable = true
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        setPadding(dp(12), dp(8), dp(12), dp(8))
        setChip(this, on)
        setOnClickListener { onClick() }
    }
    fun setChip(t: TextView, on: Boolean) {
        t.setTextColor(if (on) Color.rgb(4, 16, 32) else C.TEXT)
        t.background = ripple(round(if (on) C.ACC else C.CARD2, 18, if (on) 0 else C.LINE))
    }

    /** A list row: title, subtitle, a right-side value; tap and long press. */
    fun item(title: String, sub: String = "", right: String = "", rightCol: Int = C.ACC, onLong: (() -> Unit)? = null, onClick: (() -> Unit)? = null): LinearLayout {
        val r = row().apply { setPadding(dp(14), dp(12), dp(14), dp(12)); background = ripple(round(C.CARD, 14, C.LINE)) }
        val c = col()
        c.addView(text(title, 15f, C.TEXT, true))
        if (sub.isNotEmpty()) c.addView(text(sub, 12.5f, C.SUB).apply { setPadding(0, dp(2), 0, 0) })
        r.addView(c, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        if (right.isNotEmpty()) r.addView(text(right, 13.5f, rightCol, true).apply { setPadding(dp(10), 0, 0, 0); gravity = Gravity.END })
        if (onClick != null) r.setOnClickListener { onClick() }
        if (onLong != null) r.setOnLongClickListener { onLong(); true }
        r.layoutParams = lp(bottom = 8)
        return r
    }
    fun badge(s: String, col: Int) = text(s, 11f, col, true).apply { setPadding(dp(8), dp(3), dp(8), dp(3)); background = round(Color.argb(40, Color.red(col), Color.green(col), Color.blue(col)), 10) }

    fun scroll(content: View) = ScrollView(ctx).apply { isFillViewport = true; addView(content); isVerticalScrollBarEnabled = false }

    fun dialog() = AlertDialog.Builder(ctx, android.R.style.Theme_DeviceDefault_Dialog_Alert)
    fun confirm(title: String, msg: String, yes: String, danger: Boolean = false, ok: () -> Unit) {
        dialog().setTitle(title).setMessage(msg).setPositiveButton(yes) { _, _ -> ok() }.setNegativeButton("Cancel", null).show()
    }
    fun input(title: String, hint: String, init: String, numeric: Boolean = false, ok: (String) -> Unit) {
        val e = EditText(ctx).apply { setText(init); this.hint = hint; setSelectAllOnFocus(true); setSingleLine()
            inputType = if (numeric) InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL else InputType.TYPE_CLASS_TEXT }
        val box = FrameLayout(ctx).apply { setPadding(dp(20), dp(8), dp(20), 0); addView(e) }
        dialog().setTitle(title).setView(box).setPositiveButton("OK") { _, _ -> ok(e.text.toString().trim()) }.setNegativeButton("Cancel", null).show()
    }
    fun pick(title: String, items: List<String>, cur: Int, ok: (Int) -> Unit) {
        dialog().setTitle(title).setSingleChoiceItems(items.toTypedArray(), cur) { dlg, w -> dlg.dismiss(); ok(w) }.setNegativeButton("Cancel", null).show()
    }
}
