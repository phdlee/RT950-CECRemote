package com.cec.bleremote

/* Models.kt - what the radio keeps, as the CEC RT-950 Manager reads it: CPK1 package headers (Cec.Core/Apps), QSO log records
   (Memory/SwDb.cs QsoRec), memory channels (Memory/Channel.cs), SSTV pictures (Memory/SsiPicture.cs, apps/sstv/main.c) and the
   CPF1 HF forecast (Memory/Swpc27.cs). Keep them in step with those files. */

import android.graphics.Bitmap
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import kotlin.math.*

object Cpk {
    class Header(val size: Int, val crc: Long, val name: String, val version: String, val author: String, val desc: String,
                 val kindCode: Int, val role: Int, val cfgBytes: Int, val dataKb: Int)
    fun parseHeader(h: ByteArray): Header? {
        if (h.size < 128 || Dock.u32(h, 0) != 0x314B5043L) return null
        return Header(Dock.u32(h, 8).toInt(), Dock.u32(h, 12), Dock.cstr(h, 16, 16), Dock.cstr(h, 32, 8), Dock.cstr(h, 40, 16), Dock.cstr(h, 56, 64),
            Dock.u16(h, 120), Dock.u16(h, 122), Dock.u16(h, 124), Dock.u16(h, 126))
    }
}

class Qso(val mode: String, val call: String, val grid: String, val utc: String, val date: String, val mhz: Double, val sent: Int, val rcvd: Int, val digital: Boolean, val by: String) {
    val sentText get() = if (digital) String.format(Locale.US, "%+03d", sent) else ""
    val rcvdText get() = if (digital) String.format(Locale.US, "%+03d", rcvd) else if (rcvd == 127) "" else "S${sUnit(rcvd)} $rcvd dBm"
    val rst get() = if (rcvd == 127) "" else "5${sUnit(rcvd)}" + if (mode == "CW" || mode == "FCW") "9" else ""
    companion object {
        private val MODES = arrayOf("FT8", "FT4", "CW", "FM", "AM", "DSB", "FCW", "?")
        private val SRC = arrayOf("", "CW auto", "QSO key", "app")
        fun sUnit(dbm: Int) = ((dbm + 127) / 6).coerceIn(1, 9)
        fun parse(b: ByteArray, o: Int): Qso? {
            if (b[o] != 'Q'.code.toByte()) return null
            val mode = b[o + 1].toInt() and 0xFF; val dig = mode <= 1
            val f10 = Dock.u32(b, o + 18); val u = Dock.u32(b, o + 22)
            val day = b[o + 26].toInt() and 0xFF; val mon = b[o + 27].toInt() and 0xFF; val yr = b[o + 28].toInt() and 0xFF
            return Qso(MODES[minOf(mode, 7)], Dock.cstr(b, o + 2, 12), if (dig) Dock.cstr(b, o + 14, 4) else "",
                if (u == 0xFFFFFFFFL) "" else String.format(Locale.US, "%02d%02d%02d", u / 3600, u / 60 % 60, u % 60),
                if (yr == 0) "" else String.format(Locale.US, "20%02d%02d%02d", yr, mon, day), f10 / 100000.0,
                b[o + 29].toInt(), b[o + 30].toInt(), dig, if (dig) "FT8 auto" else SRC[(b[o + 31].toInt()) and 3])
        }
        fun adif(list: List<Qso>): String {
            val sb = StringBuilder("CEC Remote ADIF export (RT-950 Pro QSO log)\n<ADIF_VER:5>3.1.4 <PROGRAMID:10>CEC Remote <EOH>\n")
            fun f(n: String, v: String) { if (v.isNotEmpty()) sb.append("<$n:${v.length}>$v ") }
            for (r in list) {
                f("CALL", r.call); f("GRIDSQUARE", r.grid)
                when (r.mode) { "FT4" -> { f("MODE", "MFSK"); f("SUBMODE", "FT4") }; "FCW" -> f("MODE", "CW"); "DSB" -> f("MODE", "FM"); else -> f("MODE", if (r.mode == "?") "" else r.mode) }
                f("FREQ", String.format(Locale.US, "%.6f", r.mhz)); f("QSO_DATE", r.date); f("TIME_ON", r.utc)
                if (r.digital) { f("RST_SENT", r.sentText); f("RST_RCVD", r.rcvdText) } else { f("RST_RCVD", r.rst); if (r.rcvd != 127) f("COMMENT", "signal ${r.rcvd} dBm") }
                sb.append("<EOR>\n")
            }
            return sb.toString()
        }
    }
}

class Channel(val no: Int, src: ByteArray, off: Int) {
    val r = src.copyOfRange(off, off + 32)
    val empty get() = r[0] == 0xFF.toByte() || r[3] == 0.toByte()
    val zone get() = (no - 1) / 99 + 1
    val inZone get() = (no - 1) % 99 + 1
    private fun bcd(o: Int): Long { var v = 0L; for (i in 3 downTo 0) v = v * 100 + ((r[o + i].toInt() shr 4) and 15) * 10 + (r[o + i].toInt() and 15); return v }
    val rxF10 get() = bcd(0)
    val txF10 get() = bcd(4)
    val name: String get() { var n = 0; while (n < 12 && r[20 + n] != 0.toByte() && r[20 + n] != 0xFF.toByte()) n++; return String(r, 20, n, Charsets.ISO_8859_1) }
    val rxTone get() = tone(Dock.u16(r, 8))
    val txTone get() = tone(Dock.u16(r, 10))
    val power get() = when (r[14].toInt() and 15) { 0 -> "H"; 1 -> "M"; else -> "L" }
    val narrow get() = (r[15].toInt() and 0x40) != 0
    val mod get() = arrayOf("FM", "AM", "DSB", "CW")[r[15].toInt() and 3]
    val offsetText: String get() { val d = txF10 - rxF10; return if (d == 0L) "" else String.format(Locale.US, "%+.4f", d / 100000.0) }
    fun csv() = if (empty) "$no,$zone,,,,,,,," else "$no,$zone,${name.replace(',', ' ')},${mhz(rxF10)},${mhz(txF10)},$rxTone,$txTone,$power,$mod,${if (narrow) 1 else 0}"
    companion object {
        private val DCS = intArrayOf(0x13, 0x15, 0x16, 0x19, 0x1A, 0x1E, 0x23, 0x27, 0x29, 0x2B, 0x2C, 0x35, 0x39, 0x3A, 0x3B, 0x3C, 0x4C, 0x4D, 0x4E, 0x52, 0x55, 0x59, 0x5A, 0x5C, 0x63, 0x65,
            0x6A, 0x6D, 0x6E, 0x72, 0x75, 0x7A, 0x7C, 0x85, 0x8A, 0x93, 0x95, 0x96, 0xA3, 0xA4, 0xA5, 0xA6, 0xA9, 0xAA, 0xAD, 0xB1, 0xB3, 0xB5, 0xB6, 0xB9, 0xBC, 0xC6, 0xC9, 0xCD, 0xD5, 0xD9, 0xDA,
            0xE3, 0xE6, 0xE9, 0xEE, 0xF4, 0xF5, 0xF9, 0x109, 0x10A, 0x10B, 0x113, 0x119, 0x11A, 0x125, 0x126, 0x12A, 0x12C, 0x12D, 0x132, 0x134, 0x135, 0x136, 0x143, 0x146, 0x14E, 0x153, 0x156,
            0x15A, 0x166, 0x175, 0x186, 0x18A, 0x194, 0x197, 0x199, 0x19A, 0x1AC, 0x1B2, 0x1B4, 0x1C3, 0x1CA, 0x1D3, 0x1D9, 0x1DA, 0x1DC, 0x1E3, 0x1EC)
        const val CSV_HEADER = "no,zone,name,rx_mhz,tx_mhz,rx_tone,tx_tone,power,mod,narrow"
        fun mhz(f10: Long) = String.format(Locale.US, "%.5f", f10 / 100000.0)
        fun tone(t: Int): String = when {
            t == 0 || t == 0xFFFF -> ""
            t <= 105 -> "D" + Integer.toOctalString(DCS.getOrElse(t - 1) { 0 }).padStart(3, '0') + "N"
            t <= 250 -> "D" + Integer.toOctalString(DCS.getOrElse(t - 106) { 0 }).padStart(3, '0') + "I"
            else -> String.format(Locale.US, "%.1f", t / 10.0)
        }
    }
}

/** The SSTV app's picture files (240 x 192, 4:2:0 YCbCr, 4-bit DPCM rows) - apps/sstv/main.c enc_row / dec_row. */
object Ssi {
    const val W = 240; const val H = 192; private const val HDR = 32; private const val PAIR = 364
    private val Q = intArrayOf(-80, -52, -34, -22, -14, -8, -4, -1, 1, 4, 8, 14, 22, 34, 52, 80)
    private fun cl(v: Int) = if (v < 0) 0 else if (v > 255) 255 else v
    fun isSsi(b: ByteArray) = b.size >= 64 && b[0] == 'S'.code.toByte() && b[1] == 'S'.code.toByte() && b[2] == 'I'.code.toByte() && b[3] == '1'.code.toByte()

    private fun decRow(s: ByteArray, off: Int, n: Int, v: IntArray) {
        var p = s[off].toInt() and 0xFF; v[0] = p
        for (x in 1 until n) { val k = ((s[off + 1 + (x - 1) / 2].toInt() and 0xFF) shr (if ((x - 1) and 1 != 0) 4 else 0)) and 15; p = cl(p + Q[k]); v[x] = p }
    }
    private fun encRow(v: IntArray, n: Int, d: ByteArray, off: Int) {
        var p = v[0]; d[off] = p.toByte()
        for (i in 1..n / 2) d[off + i] = 0
        for (x in 1 until n) {
            val dd = v[x] - p; var best = 0; var bd = Int.MAX_VALUE
            for (i in 0 until 16) { val e = abs(dd - Q[i]); if (e < bd) { bd = e; best = i } }
            p = cl(p + Q[best])
            d[off + 1 + (x - 1) / 2] = (d[off + 1 + (x - 1) / 2].toInt() or (if ((x - 1) and 1 != 0) best shl 4 else best)).toByte()
        }
    }
    fun decode(f: ByteArray): Bitmap {
        if (!isSsi(f)) throw IllegalArgumentException("not an SSTV picture (SSI1)")
        val w = Dock.u16(f, 4); val h = Dock.u16(f, 6)
        if (w != W || h <= 0 || h > H) throw IllegalArgumentException("SSTV picture size $w x $h")
        val pairs = minOf(h / 2, (f.size - HDR) / PAIR)
        val px = IntArray(W * h) { 0xFF000000.toInt() }
        val y0 = IntArray(W); val y1 = IntArray(W); val cb = IntArray(W / 2); val cr = IntArray(W / 2)
        for (p in 0 until pairs) {
            val o = HDR + p * PAIR
            decRow(f, o, W, y0); decRow(f, o + 121, W, y1); decRow(f, o + 242, W / 2, cb); decRow(f, o + 303, W / 2, cr)
            for (k in 0..1) for (x in 0 until W) {
                val y = if (k == 0) y0[x] else y1[x]; val b = cb[x / 2] - 128; val r = cr[x / 2] - 128
                val R = cl(y + ((359 * r) shr 8)); val G = cl(y - ((88 * b + 183 * r) shr 8)); val B = cl(y + ((454 * b) shr 8))
                px[(p * 2 + k) * W + x] = (0xFF shl 24) or ((R and 0xF8 or (R shr 5)) shl 16) or ((G and 0xFC or (G shr 6)) shl 8) or (B and 0xF8 or (B shr 5))
            }
        }
        return Bitmap.createBitmap(px, W, h, Bitmap.Config.ARGB_8888)
    }
    /** A 240 x 192 bitmap as an .ssi file (header mode 0 / how 0 = from the PC, trailer with every row). */
    fun encode(bm: Bitmap, utcMs: Long): ByteArray {
        val img = if (bm.width == W && bm.height == H) bm else Bitmap.createScaledBitmap(bm, W, H, true)
        val px = IntArray(W * H); img.getPixels(px, 0, W, 0, 0, W, H)
        val pairs = H / 2
        val f = ByteArray(HDR + pairs * PAIR + 32)
        f[0] = 'S'.code.toByte(); f[1] = 'S'.code.toByte(); f[2] = 'I'.code.toByte(); f[3] = '1'.code.toByte()
        f[4] = W.toByte(); f[6] = H.toByte(); f[11] = 1; f[12] = H.toByte()
        Dock.le32(utcMs / 1000).copyInto(f, 20)
        val y0 = IntArray(W); val y1 = IntArray(W); val cb = IntArray(W / 2); val cr = IntArray(W / 2)
        for (p in 0 until pairs) {
            var x = 0
            while (x < W) {
                var sb = 0; var sr = 0
                for (k in 0 until 4) {
                    val yy = p * 2 + (k shr 1); val xx = x + (k and 1); val c = px[yy * W + xx]
                    val r = (c shr 16) and 0xFF; val g = (c shr 8) and 0xFF; val b = c and 0xFF
                    (if ((k shr 1) == 0) y0 else y1)[xx] = (77 * r + 150 * g + 29 * b) shr 8
                    sb += (-43 * r - 85 * g + 128 * b) shr 8; sr += (128 * r - 107 * g - 21 * b) shr 8
                }
                cb[x / 2] = cl(sb / 4 + 128); cr[x / 2] = cl(sr / 4 + 128)
                x += 2
            }
            val o = HDR + p * PAIR
            encRow(y0, W, f, o); encRow(y1, W, f, o + 121); encRow(cb, W / 2, f, o + 242); encRow(cr, W / 2, f, o + 303)
        }
        val t = HDR + pairs * PAIR
        f[t] = 'S'.code.toByte(); f[t + 1] = 'S'.code.toByte(); f[t + 2] = 'I'.code.toByte(); f[t + 3] = 'E'.code.toByte()
        f[t + 4] = H.toByte(); f[t + 7] = 100
        return f
    }
}

/** The NOAA SWPC 27-day outlook as the radio's CPF1 HF forecast (Cec.Core/Memory/Swpc27.cs: the same model, the same bytes). */
object Swpc {
    const val URL = "https://services.swpc.noaa.gov/text/27-day-outlook.txt"
    class Day(val utcMs: Long, val sfi: Int, val ap: Int, val kp: Int)
    class Region(val name: String, val lat: Double, val lon: Double)
    val BANDS = intArrayOf(80, 40, 30, 20, 17, 15, 12, 10)
    private val MHZ = doubleArrayOf(3.6, 7.1, 10.12, 14.2, 18.1, 21.2, 24.9, 28.5)
    private val TARGETS = listOf(Region("EU", 50.0, 10.0), Region("NA-E", 40.0, -75.0), Region("NA-W", 37.0, -120.0), Region("JA", 36.0, 139.0),
        Region("VK", -33.0, 151.0), Region("SA", -23.0, -46.0), Region("AF", -26.0, 28.0), Region("SEA", 1.3, 103.8), Region("AS", 28.0, 77.0))
    private val MON = listOf("JAN", "FEB", "MAR", "APR", "MAY", "JUN", "JUL", "AUG", "SEP", "OCT", "NOV", "DEC")

    fun parse(text: String): List<Day> {
        val re = Regex("""^\s*(\d{4})\s+([A-Za-z]{3})\s+(\d{1,2})\s+(\d+)\s+(\d+)\s+(\d+)""", RegexOption.MULTILINE)
        val out = ArrayList<Day>()
        for (m in re.findAll(text)) {
            val mi = MON.indexOf(m.groupValues[2].uppercase()); if (mi < 0) continue
            val c = Calendar.getInstance(TimeZone.getTimeZone("UTC")); c.clear(); c.set(m.groupValues[1].toInt(), mi, m.groupValues[3].toInt())
            out.add(Day(c.timeInMillis, m.groupValues[4].toInt(), m.groupValues[5].toInt(), m.groupValues[6].toInt()))
        }
        return out.sortedBy { it.utcMs }.take(27)
    }
    private fun rad(d: Double) = d * PI / 180; private fun deg(r: Double) = r * 180 / PI
    private fun cosZen(lat: Double, lon: Double, tMs: Long): Double {
        val c = Calendar.getInstance(TimeZone.getTimeZone("UTC")); c.timeInMillis = tMs
        val hours = c.get(Calendar.HOUR_OF_DAY) + c.get(Calendar.MINUTE) / 60.0 + c.get(Calendar.SECOND) / 3600.0
        val doy = c.get(Calendar.DAY_OF_YEAR) + hours / 24
        val decl = rad(-23.44 * cos(2 * PI / 365 * (doy + 10))); val ha = rad(15 * (hours - 12) + lon)
        return sin(rad(lat)) * sin(decl) + cos(rad(lat)) * cos(decl) * cos(ha)
    }
    private fun foF2(lat: Double, lon: Double, t: Long, sfi: Int): Double {
        val r = max(0.0, 1.61 * (sfi - 49.4)); val day = 6.0 + 0.045 * r; val night = 2.8 + 0.018 * r
        val cz = cosZen(lat, lon, t)
        val k = if (cz <= -0.1) 0.0 else if (cz >= 0.2) sqrt(min(1.0, (cz + 0.1) / 1.1)) else (cz + 0.1) / 0.3 * sqrt(0.3 / 1.1)
        var f = night + (day - night) * k
        val al = abs(lat)
        if (al > 55) f *= 1 - (al - 55) / 70 else if (al < 25) f *= 1 + (25 - al) / 100
        return f
    }
    private fun luf(lat: Double, lon: Double, t: Long, sfi: Int): Double { val cz = cosZen(lat, lon, t); return if (cz <= 0) 2.0 else 2.0 + 0.035 * sfi * cz.pow(0.75) }
    private fun along(la1: Double, lo1: Double, la2: Double, lo2: Double, f: Double): Pair<Double, Double> {
        val p1 = rad(la1); val l1 = rad(lo1); val p2 = rad(la2); val l2 = rad(lo2)
        val d = 2 * asin(sqrt(sin((p2 - p1) / 2).pow(2) + cos(p1) * cos(p2) * sin((l2 - l1) / 2).pow(2)))
        if (d < 1e-9) return la1 to lo1
        val a = sin((1 - f) * d) / sin(d); val b = sin(f * d) / sin(d)
        val x = a * cos(p1) * cos(l1) + b * cos(p2) * cos(l2); val y = a * cos(p1) * sin(l1) + b * cos(p2) * sin(l2); val z = a * sin(p1) + b * sin(p2)
        return deg(atan2(z, sqrt(x * x + y * y))) to deg(atan2(y, x))
    }
    fun distKm(la1: Double, lo1: Double, la2: Double, lo2: Double): Double {
        val p1 = rad(la1); val p2 = rad(la2); val dl = rad(lo2 - lo1)
        return 6371 * acos((sin(p1) * sin(p2) + cos(p1) * cos(p2) * cos(dl)).coerceIn(-1.0, 1.0))
    }
    private fun bearing(la1: Double, lo1: Double, la2: Double, lo2: Double): Double {
        val p1 = rad(la1); val p2 = rad(la2); val dl = rad(lo2 - lo1)
        return (deg(atan2(sin(dl) * cos(p2), cos(p1) * sin(p2) - sin(p1) * cos(p2) * cos(dl))) + 360) % 360
    }
    /** 0 closed, 1 poor, 2 fair, 3 good */
    fun level(hl: Double, ho: Double, r: Region, f: Double, t: Long, d: Day): Int {
        val km = distKm(hl, ho, r.lat, r.lon); val hops = max(1, ceil(km / 3500).toInt())
        val hop = km / hops; val fr = 1.0 / (2 * hops)
        val c1 = along(hl, ho, r.lat, r.lon, fr); val c2 = along(hl, ho, r.lat, r.lon, 1 - fr)
        val fo = min(foF2(c1.first, c1.second, t, d.sfi), foF2(c2.first, c2.second, t, d.sfi))
        val m = 1 + 2.4 * min(hop, 3000.0) / 3000
        val muf = fo * m; val lf = max(luf(c1.first, c1.second, t, d.sfi), luf(c2.first, c2.second, t, d.sfi)) * (1 + 0.15 * (hops - 1))
        var lv = if (f > muf * 1.15) 0 else if (f > muf) 1 else if (f > muf * 0.85) 2 else if (f > lf * 1.3) 3 else if (f > lf) 2 else 0
        val polar = abs(c1.first) > 50 || abs(c2.first) > 50 || abs(along(hl, ho, r.lat, r.lon, 0.5).first) > 55
        if (d.kp >= 5 && polar) lv -= 1
        if (d.kp >= 6) lv -= 1
        if (d.kp >= 7 && polar) lv -= 1
        return max(0, lv)
    }
    fun regionsFor(lat: Double, lon: Double) = TARGETS.filter { distKm(lat, lon, it.lat, it.lon) > 800 }.take(6)
    fun bandMHz(k: Int) = MHZ[k]

    fun build(days: List<Day>, lat: Double, lon: Double, grid: String, builtMs: Long): ByteArray {
        if (days.isEmpty()) throw IllegalArgumentException("the outlook has no days")
        val regs = regionsFor(lat, lon); val nd = min(27, days.size)
        val b = java.io.ByteArrayOutputStream()
        fun u8(v: Int) = b.write(v and 0xFF)
        fun u16(v: Int) { u8(v); u8(v shr 8) }
        fun u32(v: Long) { for (i in 0 until 4) u8((v shr (8 * i)).toInt()) }
        b.write("CPF1".toByteArray()); u8(1); u8(nd); u8(regs.size); u8(8); u8(12); u8(2)
        u16(Math.round(lat * 100).toInt()); u16(Math.round(lon * 100).toInt())
        b.write(grid.uppercase().padEnd(6, '\u0000').take(6).toByteArray(Charsets.ISO_8859_1))
        val d0 = days[0].utcMs
        u32(d0 / 1000); u32(builtMs / 1000); u16(0); u16(0)
        for (x in BANDS) u8(x)
        for (r in regs) { b.write(r.name.padEnd(4, '\u0000').take(4).toByteArray()); u16(Math.round(bearing(lat, lon, r.lat, r.lon)).toInt()); u16(Math.round(distKm(lat, lon, r.lat, r.lon) / 10).toInt()) }
        for (i in 0 until nd) { u16(days[i].sfi); u8(min(255, days[i].ap)); u8(min(255, days[i].kp * 10)) }
        for (i in 0 until nd) for (r in regs) for (k in 0 until 8) {
            var v = 0L
            for (s in 0 until 12) v = v or (level(lat, lon, r, MHZ[k], d0 + i * 86400_000L + (s * 2 + 1) * 3600_000L, days[i]).toLong() shl (2 * s))
            u8(v.toInt()); u8((v shr 8).toInt()); u8((v shr 16).toInt())
        }
        val a = b.toByteArray()
        if (a.size > 4096) throw IllegalArgumentException("the forecast is ${a.size} bytes (4096 at most)")
        a[28] = a.size.toByte(); a[29] = (a.size shr 8).toByte()
        var c = 0
        for (i in 32 until a.size) { c = c xor ((a[i].toInt() and 0xFF) shl 8); repeat(8) { c = if (c and 0x8000 != 0) ((c shl 1) xor 0x1021) and 0xFFFF else (c shl 1) and 0xFFFF } }
        a[30] = c.toByte(); a[31] = (c shr 8).toByte()
        return a
    }
    /** built (unix s), day0 (unix s), days, grid - or null */
    fun header(h: ByteArray): Triple<Long, Int, String>? {
        if (h.size < 32 || String(h, 0, 4, Charsets.ISO_8859_1) != "CPF1" || h[5].toInt() == 0 || h[5] > 27) return null
        return Triple(Dock.u32(h, 24), h[5].toInt(), Dock.cstr(h, 14, 6))
    }
}

object Maidenhead {
    fun grid(lat: Double, lon: Double): String {
        val lo = lon + 180; val la = lat + 90
        val a = ('A' + (lo / 20).toInt()); val b = ('A' + (la / 10).toInt())
        val c = ('0' + ((lo % 20) / 2).toInt()); val d = ('0' + (la % 10).toInt())
        val e = ('a' + (((lo % 2) * 12).toInt())); val f = ('a' + (((la % 1) * 24).toInt()))
        return "$a$b$c$d$e$f"
    }
}
