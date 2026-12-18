package com.cec.bleremote

/* RadioPage.kt - the live radio: frequency (the dial, steps, keypad entry), VFO A/B, mode, the S-meter, squelch / TX state.
   The radio takes frequency and mode only on its main screen (ui_cat_set_freq / ui_cat_set_mode); the page says so. */

import android.text.SpannableString
import android.text.Spanned
import android.text.style.RelativeSizeSpan
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import java.util.Locale

class RadioPage(private val a: MainActivity) : Page {
    private val u = a.u
    override val view: View
    private val tvFreq: TextView; private val tvVfo: TextView; private val tvMode: TextView; private val tvSq: TextView; private val tvTx: TextView
    private val tvNote: TextView; private val meter = SMeter(a)
    private val modeChips = ArrayList<Pair<Int, TextView>>(); private val stepChips = ArrayList<Pair<Int, TextView>>()
    private val STEPS = intArrayOf(100, 1000, 2500, 5000, 6250, 10000, 12500, 25000, 100000, 1000000)
    private var step = a.prefs.getInt("step", 12500)
    private var curF10 = 0L; private var wantF10 = 0L; private var wantT = 0L
    private var lastMode = -1

    init {
        val root = u.col(14)
        /* the display card */
        val disp = u.card(16)
        val badges = u.row()
        tvVfo = u.badge("VFO -", C.ACC); tvMode = u.badge("--", C.AMBER); tvSq = u.badge("SQL", C.DIM); tvTx = u.badge("TX", C.DIM)
        for (b in listOf(tvVfo, tvMode, tvSq, tvTx)) badges.addView(b, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { rightMargin = u.dp(6) })
        disp.addView(badges)
        tvFreq = u.mono("---.---", 46f, C.TEXT).apply { gravity = Gravity.END; setPadding(0, u.dp(10), 0, u.dp(2)); setOnClickListener { keypad() } }
        disp.addView(tvFreq, u.lp())
        disp.addView(u.text("MHz", 11f, C.SUB).apply { gravity = Gravity.END }, u.lp())
        disp.addView(meter, u.lp(h = u.dp(34), top = 12))
        tvNote = u.text("", 12.5f, C.AMBER).apply { visibility = View.GONE; setPadding(0, u.dp(8), 0, 0) }
        disp.addView(tvNote)
        root.addView(disp, u.lp(bottom = 12))

        /* VFO + mode */
        val r1 = u.row()
        r1.addView(u.button("A / B", Ui.B.SOFT) { if (ok()) a.link.job("VFO", { it.dock.vfoToggle() }) }, u.wlp(1f, 0))
        val modes = u.row()
        for ((m, n) in listOf(0x08 to "FM", 0x88 to "FM-N", 0x04 to "AM", 0x01 to "USB", 0x00 to "LSB")) {
            val c = u.chip(n, false) { if (ok()) { a.link.mode(m); lastMode = m; markModes(m) } }
            modeChips.add(m to c); modes.addView(c, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { leftMargin = u.dp(6) })
        }
        r1.addView(HorizontalScrollView(a).apply { isHorizontalScrollBarEnabled = false; addView(modes) }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 3f))
        root.addView(r1, u.lp(bottom = 10))

        /* steps */
        root.addView(u.section("Step"))
        val steps = u.row()
        for (s in STEPS) {
            val c = u.chip(stepLabel(s), s == step) { step = s; a.prefs.edit().putInt("step", s).apply(); stepChips.forEach { (v, t) -> u.setChip(t, v == s) } }
            stepChips.add(s to c); steps.addView(c, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { rightMargin = u.dp(6) })
        }
        root.addView(HorizontalScrollView(a).apply { isHorizontalScrollBarEnabled = false; addView(steps) }, u.lp(bottom = 8))

        /* the dial with up / down / keypad */
        val r2 = u.row()
        val side = u.col()
        side.addView(u.button("▲", Ui.B.SOFT) { tune(1) }, u.lp(bottom = 8))
        side.addView(u.button("Enter", Ui.B.PRIMARY) { keypad() }, u.lp(bottom = 8))
        side.addView(u.button("▼", Ui.B.SOFT) { tune(-1) }, u.lp())
        r2.addView(side, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        r2.addView(Dial(a) { tune(it) }, LinearLayout.LayoutParams(0, u.dp(230), 2.2f).apply { leftMargin = u.dp(12) })
        root.addView(r2, u.lp(top = 4))
        view = u.scroll(root)
        a.link.onStatus = { st -> status(st) }
    }

    private fun stepLabel(h: Int) = when { h >= 1000000 -> "${h / 1000000}M"; h >= 1000 -> if (h % 1000 == 0) "${h / 1000}k" else "${h / 1000.0}k"; else -> "$h" }
    private fun ok(): Boolean {
        if (!a.link.online) { a.toast("Connect to the radio first"); return false }
        val s = a.link.status
        if (s != null && s.ui != 0) { a.toast("The radio is not on its main screen"); return false }
        return true
    }
    private fun markModes(m: Int) { modeChips.forEach { (v, t) -> u.setChip(t, v == m) } }

    private fun showFreq(f10: Long) {
        val mhz = f10 / 100000; val khz = (f10 / 100) % 1000; val hz = f10 % 100
        val s = SpannableString(String.format(Locale.US, "%d.%03d.%02d", mhz, khz, hz))
        s.setSpan(RelativeSizeSpan(0.55f), s.length - 3, s.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        tvFreq.text = s
    }
    private fun tune(d: Int) {
        if (!ok() || curF10 == 0L) return
        val st = step / 10L
        val base = if (wantF10 != 0L) wantF10 else curF10
        wantF10 = (Math.floorDiv(base, st) + d) * st
        if (d < 0 && base % st != 0L) wantF10 = Math.floorDiv(base, st) * st + (d + 1) * st
        wantT = System.currentTimeMillis()
        showFreq(wantF10); a.link.tune(wantF10)
    }
    private fun keypad() {
        if (!ok()) return
        u.input("Frequency (MHz)", "145.500", if (curF10 > 0) String.format(Locale.US, "%.5f", curF10 / 100000.0) else "", true) { t ->
            val v = t.replace(',', '.').toDoubleOrNull()
            if (v == null || v < 1 || v > 999.99999) { a.toast("1 .. 999.99999 MHz"); return@input }
            wantF10 = Math.round(v * 100000); wantT = System.currentTimeMillis(); showFreq(wantF10); a.link.tune(wantF10)
        }
    }

    fun status(s: Dock.Status) {
        curF10 = s.f10
        if (wantF10 != 0L && (s.f10 == wantF10 || System.currentTimeMillis() - wantT > 1500)) wantF10 = 0L
        if (wantF10 == 0L) showFreq(s.f10)
        tvVfo.text = "VFO " + when (s.vfoB) { true -> "B"; false -> "A"; null -> "-" }
        tvMode.text = Dock.modeName(s.mode)
        if (s.mode != lastMode) { lastMode = s.mode; markModes(s.mode) }
        tvSq.setTextColor(if (s.sqOpen) C.GREEN else C.DIM); tvSq.text = if (s.sqOpen) "SQL OPEN" else "SQL"
        tvTx.setTextColor(if (s.tx) C.RED else C.DIM)
        meter.tx = s.tx; meter.s = s.s
        if (s.ui != 0) { tvNote.visibility = View.VISIBLE; tvNote.text = "The radio shows another screen: frequency and mode changes need its main screen." }
        else tvNote.visibility = View.GONE
    }

    override fun onShow() { a.link.pollWanted = true }
    override fun onHide() { a.link.pollWanted = false }
}
