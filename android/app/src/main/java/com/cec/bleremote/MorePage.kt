package com.cec.bleremote

/* MorePage.kt - clock and position (0x3400 / 0x3410), the QSO log (0x3300 + SPI 0x061000, ADIF), the HF forecast (the NOAA SWPC
   27-day outlook -> CPF1 -> SPI 0x2FF000, as the Manager's Swpc27.cs), the voice lab, the logs. */

import android.Manifest
import android.annotation.SuppressLint
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.location.Location
import android.location.LocationManager
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*
import java.text.SimpleDateFormat
import java.util.*

class MorePage(private val a: MainActivity) : Page {
    private val u = a.u
    private val frame = FrameLayout(a)
    override val view: View = frame
    private val menu: View
    private var qso: List<Qso> = emptyList()

    init {
        val root = u.col(14)
        root.addView(u.title("More"))
        fun entry(t: String, s: String, f: () -> Unit) = root.addView(u.item(t, s, "›", C.SUB) { f() })
        entry("Clock & position", "set the radio's clock and position from the phone", { clockPage() })
        entry("QSO log", "contacts logged in the radio, ADIF export", { qsoPage() })
        entry("HF forecast", "NOAA 27-day outlook to the radio", { forecastPage() })
        entry("Voice lab", "the receiver's audio on the phone (CEC BT Voice app)", { a.show(a.voice) })
        entry("Logs", "this app's log and the radio's log", { logPage() })
        entry("About", "CEC Remote ${BuildConfig.VERSION_NAME}", { about() })
        menu = u.scroll(root)
        frame.addView(menu)
    }
    override fun onHide() { frame.removeAllViews(); frame.addView(menu) }

    private fun sub(title: String, body: LinearLayout): LinearLayout {
        val root = u.col(14)
        val r = u.row()
        r.addView(u.text("←", 22f, C.ACC, true).apply { setPadding(u.dp(4), 0, u.dp(14), 0); setOnClickListener { frame.removeAllViews(); frame.addView(menu) } })
        r.addView(u.text(title, 20f, C.TEXT, true))
        root.addView(r, u.lp(bottom = 12))
        root.addView(body)
        frame.removeAllViews(); frame.addView(u.scroll(root))
        return body
    }
    private fun fmt(unix: Long) = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date(unix * 1000)) + " UTC"

    /* ---------------- clock & position ---------------- */
    private fun clockPage() {
        val b = sub("Clock & position", u.col())
        val clk = u.text("", 14f, C.TEXT); val pos = u.text("", 14f, C.TEXT)
        val c1 = u.card(); c1.addView(u.section("Radio clock")); c1.addView(clk)
        c1.addView(u.button("Set from the phone", Ui.B.PRIMARY) {
            a.link.job("Clock", { j -> j.dock.setClock(System.currentTimeMillis()); j.dock.readClock() }, { c -> showClock(clk, c); a.toast("The radio's clock is set") }, { a.toast(it) })
        }, u.lp(top = 10))
        b.addView(c1, u.lp(bottom = 12))
        val c2 = u.card(); c2.addView(u.section("Radio position")); c2.addView(pos)
        c2.addView(u.button("Send the phone's GPS position", Ui.B.PRIMARY) { phoneLocation { l ->
            u.confirm("Position", String.format(Locale.US, "%.5f, %.5f  (%s)\n", l.latitude, l.longitude, Maidenhead.grid(l.latitude, l.longitude)) + "Store it in the radio?", "OK") {
                a.link.job("Position", { j -> j.dock.setPosition(l.latitude, l.longitude, l.altitude.toInt()); j.dock.readPosition() }, { p -> showPos(pos, p); a.toast("Position stored") }, { a.toast(it) })
            }
        } }, u.lp(top = 10))
        b.addView(c2)
        a.link.job("Clock", { j -> j.dock.readClock() to j.dock.readPosition() }, { (c, p) -> showClock(clk, c); showPos(pos, p) }, { clk.text = it })
    }
    private fun showClock(t: TextView, c: Dock.Clock) {
        val src = when (c.src) { 1 -> "GPS"; 2 -> "Manager"; 3 -> "Bluetooth"; 4 -> "radio signal"; 5 -> "kept in sleep"; 6 -> "app"; 7 -> "GPS RTC"; 0 -> "not set"; else -> "#${c.src}" }
        val diff = c.unix * 1000 + c.ms - System.currentTimeMillis()
        t.text = if (!c.valid) "Not set" else fmt(c.unix) + "\n" + "source" + " $src  ·  " + "phone difference" + String.format(Locale.US, " %+.1f s", diff / 1000.0)
    }
    private fun showPos(t: TextView, p: Dock.Position) {
        t.text = if (p.lat == 0.0 && p.lon == 0.0) "Not known"
                 else String.format(Locale.US, "%.5f, %.5f  ·  %s  ·  %d m", p.lat, p.lon, Maidenhead.grid(p.lat, p.lon), p.alt) + if (p.unix > 0) "\n" + fmt(p.unix) else ""
    }
    @SuppressLint("MissingPermission")
    private fun phoneLocation(ok: (Location) -> Unit) {
        if (a.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            a.requestPermissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION), 2)
            a.toast("Allow the location, then tap again"); return
        }
        val lm = a.getSystemService(LocationManager::class.java)
        val best = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER).mapNotNull { try { lm.getLastKnownLocation(it) } catch (_: Exception) { null } }.maxByOrNull { it.time }
        if (best != null && System.currentTimeMillis() - best.time < 10 * 60_000) { ok(best); return }
        a.toast("Waiting for the phone's position…")
        val prov = if (lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) LocationManager.GPS_PROVIDER else LocationManager.NETWORK_PROVIDER
        @Suppress("DEPRECATION")
        try { lm.requestSingleUpdate(prov, { l -> ok(l) }, a.mainLooper) } catch (e: Exception) { if (best != null) ok(best) else a.toast(e.message ?: "") }
    }

    /* ---------------- QSO log ---------------- */
    private fun qsoPage() {
        val b = sub("QSO log", u.col())
        val info = u.text("", 13f, C.SUB); val list = u.col()
        val r = u.row()
        r.addView(u.button("Read", Ui.B.PRIMARY) {
            a.link.job("Reading the QSO log", { j -> j.dock.qsoLog { i, n -> j.progress("Reading the QSO log", i, n) } }, { l -> qso = l; showQso(info, list) }, { a.toast(it) })
        }, u.wlp(1f, 0))
        r.addView(u.button("ADIF", Ui.B.SOFT) {
            if (qso.isEmpty()) { a.toast("Read the log first"); return@button }
            a.saveFile("rt950_qso_" + SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date()) + ".adi", "text/plain", Qso.adif(qso).toByteArray())
        }, u.wlp(1f).apply { leftMargin = u.dp(8) })
        r.addView(u.button("Clear…", Ui.B.DANGER) {
            u.confirm("Clear the radio's log?", "Save it as ADIF first. The radio's ${qso.size} contacts are removed.", "Clear", true) {
                a.link.job("Clearing", { j -> j.dock.clearQsoLog() }, { qso = emptyList(); showQso(info, list); a.toast("The radio's log is cleared") }, { a.toast(it) })
            }
        }, u.wlp(1f).apply { leftMargin = u.dp(8) })
        b.addView(r, u.lp(bottom = 10)); b.addView(info, u.lp(bottom = 8)); b.addView(list)
        showQso(info, list)
    }
    private fun showQso(info: TextView, list: LinearLayout) {
        list.removeAllViews()
        info.text = if (qso.isEmpty()) "Read the log from the radio." else "${qso.size} contacts"
        for (q in qso.reversed()) {
            val d = if (q.date.length == 8) "${q.date.substring(0, 4)}-${q.date.substring(4, 6)}-${q.date.substring(6)}" else ""
            val t = if (q.utc.length == 6) "${q.utc.substring(0, 2)}:${q.utc.substring(2, 4)}" else ""
            list.addView(u.item(q.call.ifEmpty { "?" } + if (q.grid.isNotEmpty()) "  ${q.grid}" else "",
                "$d $t UTC  ·  ${String.format(Locale.US, "%.4f", q.mhz)} MHz  ·  ${q.by}" + (if (q.digital) "  ·  ${q.sentText} / ${q.rcvdText}" else if (q.rcvdText.isNotEmpty()) "  ·  ${q.rcvdText}" else ""), q.mode, C.AMBER))
        }
    }

    /* ---------------- HF forecast ---------------- */
    private fun forecastPage() {
        val b = sub("HF forecast", u.col())
        val radioInfo = u.text("", 13f, C.SUB); val st = u.text("", 13f, C.TEXT); val grid = u.col()
        val c = u.card(); c.addView(u.section("On the radio")); c.addView(radioInfo); b.addView(c, u.lp(bottom = 12))
        b.addView(u.button("Get the outlook and send it", Ui.B.PRIMARY) { buildForecast(st, grid, radioInfo) }, u.lp(bottom = 10))
        b.addView(st, u.lp(bottom = 8)); b.addView(grid)
        b.addView(u.text("A planning estimate from the NOAA SWPC 27-day outlook (solar flux, Kp), the same model as the CEC RT-950 Manager; the radio shows it in the status bar and the HF Forecast app.", 12f, C.DIM).apply { setPadding(u.dp(4), u.dp(12), u.dp(4), 0) })
        a.link.job("Forecast", { j -> Swpc.header(j.dock.readSwpc()) }, { h -> radioInfo.text = if (h == null) "None" else "built " + fmt(h.first) + "  ·  ${h.second} " + "days" + "  ·  ${h.third}" }, { radioInfo.text = it })
    }
    private fun buildForecast(st: TextView, grid: LinearLayout, radioInfo: TextView) {
        st.text = "Getting the outlook from NOAA…"
        a.link.job("Position", { j -> j.dock.readPosition() }, { p ->
            fun go(lat: Double, lon: Double) = Thread {
                try {
                    val days = Swpc.parse(String(AppsPage.http(Swpc.URL)))
                    val g = Maidenhead.grid(lat, lon)
                    val img = Swpc.build(days, lat, lon, g, System.currentTimeMillis())
                    a.ui.post {
                        st.text = "${days.size} days from " + SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date(days[0].utcMs)) +
                            "  ·  SFI ${days[0].sfi}  Ap ${days[0].ap}  Kp ${days[0].kp}  ·  $g  ·  ${img.size} B"
                        drawGrid(grid, days[0], lat, lon)
                        u.confirm("Send to the radio", "Write the forecast (${img.size} bytes) into the radio's forecast sector?", "Send") {
                            a.link.job("Sending the forecast", { j -> j.dock.writeSwpc(img) { d, n -> j.progress("Sending the forecast", d, n) }; Swpc.header(j.dock.readSwpc()) }, { h ->
                                radioInfo.text = if (h == null) "None" else "built " + fmt(h.first) + "  ·  ${h.second} " + "days" + "  ·  ${h.third}"
                                a.toast("The forecast is on the radio")
                            }, { a.toast(it) })
                        }
                    }
                } catch (e: Exception) { a.ui.post { st.text = "Failed: " + e.message } }
            }.start()
            if (p.lat != 0.0 || p.lon != 0.0) go(p.lat, p.lon) else { st.text = "The radio has no position: using the phone's"; phoneLocation { l -> go(l.latitude, l.longitude) } }
        }, { st.text = it })
    }
    private fun drawGrid(box: LinearLayout, d: Swpc.Day, lat: Double, lon: Double) {
        box.removeAllViews()
        val regs = Swpc.regionsFor(lat, lon)
        val now = System.currentTimeMillis()
        box.addView(u.section("Now (UTC " + SimpleDateFormat("HH:mm", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date(now)) + ")"))
        val card = u.card(10)
        val head = u.row(); head.addView(u.text("", 12f), LinearLayout.LayoutParams(u.dp(44), ViewGroup.LayoutParams.WRAP_CONTENT))
        for (r in regs) head.addView(u.text(r.name, 11.5f, C.SUB, true).apply { gravity = Gravity.CENTER }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        card.addView(head)
        val day = Swpc.Day(now, d.sfi, d.ap, d.kp)
        for (k in Swpc.BANDS.indices) {
            val r = u.row().apply { setPadding(0, u.dp(3), 0, u.dp(3)) }
            r.addView(u.text("${Swpc.BANDS[k]}m", 12.5f, C.TEXT, true), LinearLayout.LayoutParams(u.dp(44), ViewGroup.LayoutParams.WRAP_CONTENT))
            for (rg in regs) {
                val lv = Swpc.level(lat, lon, rg, Swpc.bandMHz(k), now, day)
                val col = when (lv) { 3 -> C.GREEN; 2 -> C.AMBER; 1 -> C.RED; else -> C.CARD2 }
                r.addView(View(a).apply { background = u.round(col, 5) }, LinearLayout.LayoutParams(0, u.dp(18), 1f).apply { leftMargin = u.dp(3); rightMargin = u.dp(3) })
            }
            card.addView(r)
        }
        box.addView(card)
        box.addView(u.text("green good · amber fair · red poor · grey closed", 11.5f, C.DIM).apply { setPadding(u.dp(4), u.dp(6), 0, 0) })
    }

    /* ---------------- logs, language, about ---------------- */
    private fun logPage() {
        val b = sub("Logs", u.col())
        val t = u.text(a.logText(), 11.5f, C.SUB).apply { typeface = Typeface.MONOSPACE; setTextIsSelectable(true) }
        val r = u.row()
        r.addView(u.button("Radio log", Ui.B.SOFT) { a.link.job("Radio log", { j -> j.dock.radioLog() }, { s -> t.text = s.ifEmpty { "(empty)" } }, { a.toast(it) }) }, u.wlp(1f, 0))
        r.addView(u.button("App log", Ui.B.SOFT) { t.text = a.logText() }, u.wlp(1f).apply { leftMargin = u.dp(8) })
        r.addView(u.button("Save", Ui.B.GHOST) { a.saveFile("cecremote_log.txt", "text/plain", t.text.toString().toByteArray()) }, u.wlp(1f).apply { leftMargin = u.dp(8) })
        b.addView(r, u.lp(bottom = 10))
        b.addView(u.card(10).apply { addView(t) })
    }
    private fun about() {
        val i = a.link.info
        u.dialog().setTitle("CEC Remote ${BuildConfig.VERSION_NAME}").setMessage(
            "The RT-950 Pro (Dock firmware) from your phone over the radio's own Bluetooth.\n\n" +
            (if (i != null) "${i.ident}\nDock API ${i.dockVer}\n\n" else "") +
            "Bluetooth: ${a.ble.rxBytes} B in, ${a.ble.txBytes} B out" + "\n\nKD8CEC · CEC RT-950 Pro").setPositiveButton("OK", null).show()
    }
}
