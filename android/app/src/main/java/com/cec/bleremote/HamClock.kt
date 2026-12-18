package com.cec.bleremote

/* HamClock.kt - the HamClock data relay (the same protocol and feeds as CECBridge's hc.cpp): the HamClock app on the radio
   (v1.6+, Link = Bluetooth) asks for its data in "$HQ,..*XX" lines on the radio's Bluetooth UART; the phone answers with
   "$HC,..*XX" lines built from the internet (space weather, DX spots, POTA, news, contests). While the relay runs it owns the
   pipe: CAT is not spoken, and when it ends the link says hello to the Dock again (Auto.kt). */

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Calendar
import java.util.TimeZone
import android.os.SystemClock
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.roundToLong

class HcRelay(private val ble: Ble, private val log: (String) -> Unit) {
    @Volatile var active = false; private set
    @Volatile var status = "off"; private set
    @Volatile var call = ""; private set
    @Volatile var grid = ""; private set
    @Volatile var requests = 0; private set
    @Volatile private var stopReq = false
    private val feeds = HcFeeds(log)
    var onChange: (() -> Unit)? = null

    fun stop() { stopReq = true }

    /** Run the relay on its own thread; [onEnd] is called (on that thread) when it is over and the pipe is free again. */
    fun start(onEnd: () -> Unit) {
        if (active) return
        active = true; stopReq = false; requests = 0; call = ""; grid = ""; status = "waiting for HamClock's HELLO"
        Thread({
            try { run() } catch (e: Exception) { log("hc: ${e.message}") }
            finally { active = false; stopReq = false; status = "off"; onChange?.invoke(); onEnd() }
        }, "hc-relay").start()
        onChange?.invoke()
    }

    private fun send(line: String) { ble.write(line.toByteArray(Charsets.ISO_8859_1)) }

    private fun readLine(waitMs: Long): String? {
        val sb = StringBuilder(); val end = SystemClock.uptimeMillis() + waitMs
        while (SystemClock.uptimeMillis() < end) {
            if (stopReq || ble.state != Ble.State.READY) return null
            val b = ble.read1(60); if (b < 0) continue
            val c = b.toChar()
            if (c == '$') { sb.setLength(0); sb.append('$'); continue }
            if (sb.isEmpty()) continue
            sb.append(c)
            if (c == '\n') return sb.toString()
            if (sb.length > 300) sb.setLength(0)
        }
        return null
    }

    private fun parse(raw: String): List<String>? {
        val a = raw.indexOf('$'); if (a < 0) return null
        val line = raw.substring(a + 1).trim()
        val st = line.lastIndexOf('*'); if (st < 0 || st + 3 > line.length) return null
        var cs = 0; for (i in 0 until st) cs = cs xor line[i].code
        val want = line.substring(st + 1, st + 3).toIntOrNull(16) ?: return null
        if (want != cs) return null
        val f = line.substring(0, st).split(',')
        return if (f.size >= 2) f else null
    }

    private fun run() {
        ble.flushIn()
        var live = false
        val t0 = SystemClock.uptimeMillis(); var lastRx = t0
        onChange?.invoke()
        log("hc: relay started")
        while (ble.state == Ble.State.READY && !stopReq) {
            val line = readLine(400)
            val now = SystemClock.uptimeMillis()
            if (line == null) {
                if (!live && now - t0 > 20000) { status = "no HELLO from HamClock"; log("hc: no HELLO"); break }
                if (live && now - lastRx > 120000) { status = "HamClock is silent"; log("hc: HamClock silent for 2 min"); break }
                continue
            }
            val f = parse(line) ?: continue
            if (f[0] != "HQ") continue
            lastRx = now
            when (f[1]) {
                "HELLO" -> {
                    call = f.getOrElse(3) { "" }; grid = f.getOrElse(4) { "" }
                    send(HcFeeds.line("HC,HI,1," + HcFeeds.field("CEC Remote", 23) + "," + HcFeeds.TOPICS))
                    live = true; status = "live $call $grid".trim(); onChange?.invoke()
                    log("hc: HELLO from $call $grid")
                }
                "GET" -> if (f.size > 2) {
                    requests++
                    status = "live · sending ${f[2]}"; onChange?.invoke()
                    answer(f[2])
                    status = "live · last ${f[2]}"; onChange?.invoke()
                }
                "PING" -> send(HcFeeds.line("HC,PONG"))
                "BYE" -> { log("hc: HamClock said BYE"); break }
            }
        }
        if (ble.state == Ble.State.READY) {
            send(HcFeeds.line("HC,BYE,relay stopped"))
            ble.drain(3000)
            Thread.sleep(400); ble.flushIn(); Thread.sleep(800)
        }
        log("hc: relay stopped ($requests requests)")
    }

    private fun answer(topic: String) {
        val lines = feeds.get(topic)
        if (lines.isEmpty()) { send(HcFeeds.line("HC,ERR,$topic,fetch failed")); log("hc: GET $topic failed"); return }
        for (l in lines) { send(l); Thread.sleep(25) }
        send(HcFeeds.line("HC,END,$topic,${lines.size}"))
        log("hc: GET $topic -> ${lines.size}")
    }
}

/** The feeds: NOAA SWPC, hamqsl.com, HamQTH, POTA, ARRL, contestcalendar.com - one call per topic, cached. */
class HcFeeds(private val log: (String) -> Unit) {
    companion object {
        const val TOPICS = "TM;SW;BC;KP;XR;SF;SN;WD;DX;PO;CT;NW"

        fun line(bodyIn: String): String {
            val body = if (bodyIn.length > 244) bodyIn.substring(0, 244) else bodyIn
            var cs = 0; for (c in body) cs = cs xor (c.code and 0xFF)
            return "$" + body + "*" + String.format("%02X", cs) + "\r\n"
        }
        fun field(s: String, max: Int): String {
            val o = StringBuilder()
            for (ch in s) {
                if (o.length >= max) break
                var c = ch
                if (c == ',') c = ';' else if (c == '$' || c == '*') c = ' '
                if (c.code in 32..126) o.append(c)
            }
            return o.toString().trim()
        }
        fun text(s: String, max: Int): String {
            val o = StringBuilder()
            for (ch in s) {
                if (o.length >= max) break
                var c = ch
                if (c == '$' || c == '*') c = ' '
                if (c.code in 32..126) o.append(c)
            }
            var r = o.toString()
            while (r.contains("  ")) r = r.replace("  ", " ")
            return r.trim()
        }
    }

    private class Entry(val at: Long, val lines: List<String>)
    private val cache = HashMap<String, Entry>()
    private var solarXml = ""; private var solarAt = 0L

    private fun ttl(t: String) = when (t) { "DX" -> 55; "PO" -> 90; "SW", "XR", "WD" -> 600; "BC", "KP", "NW" -> 1800; "SF", "SN" -> 10800; "CT" -> 21600; else -> 600 }

    fun get(topic: String): List<String> {
        val c = cache[topic]
        if (c != null && SystemClock.uptimeMillis() - c.at < ttl(topic) * 1000L) return c.lines
        val l = try { fetch(topic) } catch (e: Exception) { log("hc: $topic: ${e.message}"); emptyList() }
        if (l.isNotEmpty()) { cache[topic] = Entry(SystemClock.uptimeMillis(), l); return l }
        return c?.lines ?: emptyList()
    }

    private fun httpGet(url: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 8000; c.readTimeout = 15000; c.setRequestProperty("User-Agent", "CEC-Remote-HamClock/1.0")
        try {
            if (c.responseCode != 200) { log("hc: HTTP ${c.responseCode} $url"); return "" }
            return String(c.inputStream.use { it.readBytes() }, Charsets.UTF_8).trimEnd()
        } catch (e: Exception) { log("hc: ${e.message} $url"); return "" } finally { c.disconnect() }
    }

    private fun xmlTag(x: String, name: String): String {
        val a = "<$name>"; val i = x.indexOf(a); if (i < 0) return ""
        val j = x.indexOf('<', i + a.length); if (j < 0) return ""
        return x.substring(i + a.length, j).trim()
    }
    private fun toInt(s: String, scale: Int = 1): Int = if (s.isEmpty()) 0 else ((s.toDoubleOrNull() ?: 0.0) * scale).roundToInt()

    private fun ensureSolar(): Boolean {
        if (solarXml.isNotEmpty() && SystemClock.uptimeMillis() - solarAt < 9 * 60_000L) return true
        solarXml = httpGet("https://www.hamqsl.com/solarxml.php")
        if (solarXml.isEmpty() || !solarXml.contains("<solardata>")) { solarXml = ""; return false }
        solarAt = SystemClock.uptimeMillis(); return true
    }

    /** "2026-12-17T08:30:00Z" / "2026-12-17 08:30:00.000" -> unix seconds (UTC), or null */
    private fun parseTimeUtc(s: String): Long? {
        val t = s.replace('T', ' ').replace("Z", "").trim()
        if (t.length < 16) return null
        val y = t.substring(0, 4).toIntOrNull() ?: return null; val m = t.substring(5, 7).toIntOrNull() ?: return null
        val d = t.substring(8, 10).toIntOrNull() ?: return null; val hh = t.substring(11, 13).toIntOrNull() ?: return null
        val mm = t.substring(14, 16).toIntOrNull() ?: return null
        if (y < 2020) return null
        val c = Calendar.getInstance(TimeZone.getTimeZone("UTC")); c.clear(); c.set(y, m - 1, d, hh, mm, 0)
        val u = c.timeInMillis / 1000
        return if (u > 1700000000L) u else null
    }
    private fun nowSec() = System.currentTimeMillis() / 1000

    private fun fetch(t: String): List<String> = when (t) {
        "TM" -> listOf(line("HC,TM,${nowSec()}"))
        "SW" -> sw()
        "BC" -> bc()
        "KP" -> series("KP", "https://services.swpc.noaa.gov/products/noaa-planetary-k-index-forecast.json", 10800, 56, "time_tag", "kp")
        "XR" -> xr()
        "SF" -> series("SF", "https://services.swpc.noaa.gov/products/10cm-flux-30-day.json", 86400, 30, "time_tag", "flux")
        "SN" -> series("SN", "https://services.swpc.noaa.gov/json/solar-cycle/swpc_observed_ssn.json", 86400, 30, "Obsdate", "swpc_ssn")
        "WD" -> wd()
        "DX" -> dx()
        "PO" -> po()
        "CT" -> ct()
        "NW" -> nw()
        else -> emptyList()
    }

    private fun sw(): List<String> {
        if (!ensureSolar()) return emptyList()
        val s = solarXml
        val sfi = toInt(xmlTag(s, "solarflux")); val ssn = toInt(xmlTag(s, "sunspots")); val kp10 = toInt(xmlTag(s, "kindex"), 10)
        val a = xmlTag(s, "aindex"); val wind = toInt(xmlTag(s, "solarwind")); val bz10 = toInt(xmlTag(s, "magneticfield"), 10)
        val xr = field(xmlTag(s, "xray"), 7); val geo = field(xmlTag(s, "geomagfield"), 13); val noise = field(xmlTag(s, "signalnoise"), 9)
        val muf = xmlTag(s, "muf")
        val body = "HC,SW,${nowSec()},$sfi,$ssn,${if (a.isNotEmpty()) toInt(a).toString() else ""},$kp10,$xr,$wind,,$bz10,,${toInt(xmlTag(s, "aurora"))}," +
            "${toInt(xmlTag(s, "protonflux"))},$geo,$noise,${if (muf.isNotEmpty()) toInt(muf, 10).toString() else ""}"
        return listOf(line(body))
    }

    private fun bc(): List<String> {
        if (!ensureSolar()) return emptyList()
        val names = arrayOf("80m-40m", "30m-20m", "17m-15m", "12m-10m"); val times = arrayOf("day", "night")
        val b = CharArray(8) { '-' }
        for (k in 0 until 2) for (i in 0 until 4) {
            val needle = "<band name=\"${names[i]}\" time=\"${times[k]}\">"
            val p = solarXml.indexOf(needle)
            var v = '-'
            if (p >= 0) {
                val q = solarXml.indexOf('<', p + needle.length)
                val t = solarXml.substring(p + needle.length, if (q < 0) p + needle.length else q).trim()
                if (t.startsWith("Good", true)) v = 'G' else if (t.startsWith("Fair", true)) v = 'F' else if (t.startsWith("Poor", true)) v = 'P'
            }
            b[k * 4 + i] = v
        }
        return listOf(line("HC,BC," + String(b)))
    }

    private class Pt(val t: Long, val v: Int)
    private fun num(o: Any?): Double? = when (o) { is Number -> o.toDouble(); is String -> o.toDoubleOrNull(); else -> null }

    private fun series(type: String, url: String, step: Int, maxN: Int, tKey: String, vKey: String): List<String> {
        val body = httpGet(url); if (body.isEmpty()) return emptyList()
        val arr = JSONArray(body)
        val pts = ArrayList<Pt>()
        for (i in 0 until arr.length()) {
            var t: Long? = null; var v: Double? = null
            val e = arr.opt(i)
            if (e is JSONArray) {
                if (e.length() < 2) continue
                val ts = e.optString(0)
                if (ts == tKey || ts == "time_tag") continue
                t = parseTimeUtc(ts); v = num(e.opt(1))
            } else if (e is JSONObject) {
                t = parseTimeUtc(e.optString(tKey)); v = num(e.opt(vKey))
            }
            if (t == null || v == null || v.isNaN()) continue
            pts.add(Pt(t, if (type == "KP") (v * 10).roundToInt() else v.roundToInt()))
            if (pts.size > maxN + 10) pts.removeAt(0)
        }
        if (pts.isEmpty()) return emptyList()
        while (pts.size > maxN) pts.removeAt(0)
        fun mk(): String { val sb = StringBuilder("HC,$type,${pts[0].t},$step,${pts.size}"); for (p in pts) sb.append(',').append(p.v); return line(sb.toString()) }
        var l = mk()
        while (l.length > 250 && pts.size > 4) { pts.removeAt(0); l = mk() }
        return listOf(l)
    }

    private fun xr(): List<String> {
        val body = httpGet("https://services.swpc.noaa.gov/json/goes/primary/xrays-1-day.json"); if (body.isEmpty()) return emptyList()
        val arr = JSONArray(body)
        val tt = ArrayList<Long>(); val ff = ArrayList<Double>()
        for (i in 0 until arr.length()) {
            val e = arr.optJSONObject(i) ?: continue
            if (e.optString("energy") != "0.1-0.8nm") continue
            val f = e.optDouble("flux", 0.0); val t = parseTimeUtc(e.optString("time_tag"))
            if (t == null || f <= 0) continue
            tt.add(t); ff.add(f)
        }
        if (tt.isEmpty()) return emptyList()
        val last = tt.max()
        val t0 = (last / 1800) * 1800 - 47 * 1800
        val v = ArrayList<Int>()
        for (i in 0 until 48) {
            val a = t0 + i * 1800L; val b = a + 1800
            var f = 0.0; var any = false
            for (k in tt.indices) if (tt[k] in a until b) { if (!any || ff[k] > f) { f = ff[k]; any = true } }
            if (!any) f = if (v.isNotEmpty()) 10.0.pow((v.last() - 90) / 10.0) else 1e-8
            v.add((10 * log10(f)).roundToInt().plus(90).coerceIn(0, 255))
        }
        val sb = StringBuilder("HC,XR,$t0,1800,${v.size}"); for (x in v) sb.append(',').append(x)
        return listOf(line(sb.toString()))
    }

    private fun wd(): List<String> {
        if (!ensureSolar()) return emptyList()
        val now = nowSec(); val t0 = (now / 3600) * 3600 - 23 * 3600
        val wind = toInt(xmlTag(solarXml, "solarwind")); val bz10 = toInt(xmlTag(solarXml, "magneticfield"), 10)
        var l = ""
        for (skip in 0 until 17) {
            val sb = StringBuilder("HC,WD,${t0 + skip * 3600L},3600,${24 - skip}")
            for (i in skip until 24) sb.append(',').append(wind)
            for (i in skip until 24) sb.append(',').append(bz10)
            l = line(sb.toString())
            if (l.length <= 250) break
        }
        return listOf(l)
    }

    private fun dx(): List<String> {
        val csv = httpGet("https://www.hamqth.com/dxc_csv.php?limit=40"); if (csv.isEmpty()) return emptyList()
        val out = ArrayList<String>()
        for (row0 in csv.split('\n')) {
            if (out.size >= 12) break
            val row = row0.trim(); if (row.isEmpty()) continue
            val f = row.split('^'); if (f.size < 5) continue
            val khz = f[1].toDoubleOrNull() ?: 0.0; if (khz < 100) continue
            var t = nowSec()
            val ts = f[4]
            if (ts.length >= 15) {
                val hh = ts.substring(0, 2).toIntOrNull(); val mm = ts.substring(2, 4).toIntOrNull()
                val y = ts.substring(5, 9).toIntOrNull(); val mo = ts.substring(10, 12).toIntOrNull(); val d = ts.substring(13, 15).toIntOrNull()
                if (hh != null && mm != null && y != null && mo != null && d != null) {
                    val c = Calendar.getInstance(TimeZone.getTimeZone("UTC")); c.clear(); c.set(y, mo - 1, d, hh, mm, 0)
                    val u = c.timeInMillis / 1000; if (u > 1700000000L) t = u
                }
            }
            val call = field(f[0], 11); if (call.isEmpty()) continue
            out.add(line("HC,DX,$t,${(khz * 10).roundToLong()},$call,${field(f[2], 9)},,,${text(f[3], 21)}"))
        }
        return out
    }

    private fun po(): List<String> {
        val body = httpGet("https://api.pota.app/spot/activator"); if (body.isEmpty()) return emptyList()
        val arr = JSONArray(body)
        val out = ArrayList<String>()
        for (i in 0 until arr.length()) {
            if (out.size >= 10) break
            val e = arr.optJSONObject(i) ?: continue
            val khz = num(e.opt("frequency")) ?: 0.0
            val t = parseTimeUtc(e.optString("spotTime")) ?: nowSec()
            val la = num(e.opt("latitude"))?.let { (it * 100).roundToInt().toString() } ?: ""
            val lo = num(e.opt("longitude"))?.let { (it * 100).roundToInt().toString() } ?: ""
            out.add(line("HC,PO,$t,${(khz * 10).roundToLong()},${field(e.optString("activator"), 11)},${field(e.optString("reference"), 9)},$la,$lo," +
                "${field(e.optString("mode"), 5)},${text(e.optString("name"), 25)}"))
        }
        return out
    }

    private fun rssTitles(body: String, max: Int): List<String> {
        val out = ArrayList<String>(); var p = 0
        while (out.size < max) {
            val i = body.indexOf("<item>", p); if (i < 0) break
            val end = body.indexOf("</item>", i); if (end < 0) break
            p = end + 7
            val t0 = body.indexOf("<title>", i); val t1 = body.indexOf("</title>", t0)
            if (t0 < 0 || t1 < 0 || t1 > end) continue
            var title = body.substring(t0 + 7, t1).trim()
            if (title.startsWith("<![CDATA[")) { title = title.substring(9); val k = title.indexOf("]]>"); if (k >= 0) title = title.substring(0, k) }
            title = title.trim()
            if (title.length >= 3) out.add(title)
        }
        return out
    }
    private fun nw(): List<String> {
        val body = httpGet("https://www.arrl.org/news/rss"); if (body.isEmpty()) return emptyList()
        return rssTitles(body, 4).map { line("HC,NW,ARRL,${text(it, 75)}") }
    }
    private fun ct(): List<String> {
        val body = httpGet("https://www.contestcalendar.com/calendar.rss"); if (body.isEmpty()) return emptyList()
        val now = nowSec()
        return rssTitles(body, 6).map { line("HC,CT,$now,${now + 86400},${text(it, 39)}") }
    }

    private fun line(b: String) = HcFeeds.line(b)
}
