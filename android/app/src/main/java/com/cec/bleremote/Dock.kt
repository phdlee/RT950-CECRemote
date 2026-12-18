package com.cec.bleremote

/* Dock.kt - the RT-950 Pro Dock firmware over the BLE link: FT-817 CAT + the CEC extension (DB read / DC write) + the CECBridge
   block command (DD). The same steps as CECBridge (firmware/CECBridge/radio.cpp) and the CEC RT-950 Manager (Cec.Core):
   reads in 64-byte pieces (the module loses replies of ~192 bytes and more), writes as CRC-checked blocks that the radio reads
   back itself (no programming session, no restart). Address map: CECRT950ProBase/src/core/cat.c header. Every call blocks:
   run them on the worker thread only. */

import android.os.SystemClock

class DockException(msg: String) : Exception(msg)

class Dock(private val ble: Ble, private val log: (String) -> Unit) {
    var pieceSize = 64
    private var seq = 0
    private var winBase = -1L; private var winT = 0L
    private val pathCache = IntArray(5) { -1 }

    /* ---------------- frames ---------------- */
    private fun cmd(f: ByteArray, reply: Int, ms: Long): ByteArray { ble.flushIn(); ble.write(f); return ble.read(reply, ms) }
    private fun replyMs(n: Int) = 900L + n * 12000L / Ble.UART_BAUD + 300

    fun readExt(a: Int, len: Int): ByteArray {
        val out = ByteArray(len)
        var o = 0
        while (o < len) { val k = minOf(pieceSize, len - o); readOne(a + o, k).copyInto(out, o); o += k }
        return out
    }
    private fun readOne(a: Int, len: Int): ByteArray {
        repeat(3) {
            val r = cmd(byteArrayOf(a.toByte(), (a shr 8).toByte(), len.toByte(), (len shr 8).toByte(), 0xDB.toByte()), len + 3, replyMs(len))
            if (r.size >= len + 3 && r[0].toInt() == 0x02) {
                var s = 0; for (i in 0..len) s += r[i].toInt() and 0xFF
                if ((s and 0xFF) == (r[len + 1].toInt() and 0xFF)) return r.copyOfRange(1, len + 1)
            }
            SystemClock.sleep(80)
        }
        throw DockException("no answer from the radio (read 0x${Integer.toHexString(a)})")
    }
    /** true = accepted (77), false = refused (56); throws when the radio does not answer */
    fun writeExt(a: Int, v: Int): Boolean {
        val a0 = a and 0xFF; val a1 = (a shr 8) and 0xFF; val b = v and 0xFF
        repeat(3) {
            val r = cmd(byteArrayOf(a0.toByte(), a1.toByte(), b.toByte(), (a0 + a1 + b).toByte(), 0xDC.toByte()), 2, 1500)
            if (r.size == 2 && (r[0].toInt() and 0xFF) == 0x77) return true
            if (r.isNotEmpty() && (r[0].toInt() and 0xFF) == 0x56) return false
            SystemClock.sleep(80)
        }
        throw DockException("no answer from the radio (write 0x${Integer.toHexString(a)})")
    }
    fun must(a: Int, v: Int) { if (!writeExt(a, v)) throw DockException("the radio refused 0x${Integer.toHexString(a)} = $v") }
    private fun cmd1(p: ByteArray, op: Int, reply: Int, ms: Long = 1200): ByteArray = cmd(byteArrayOf(p[0], p[1], p[2], p[3], op.toByte()), reply, ms)

    fun readFlash(addr: Long, len: Int, prog: ((Int) -> Unit)? = null): ByteArray {
        if (SystemClock.uptimeMillis() - winT > 2000) winBase = -1
        val out = ByteArray(len); var done = 0
        while (done < len) {
            val a = addr + done; val base = a and 0x3FFF.inv().toLong()
            val n = minOf(len - done, 0x4000 - (a and 0x3FFF).toInt(), 256)
            if (winBase != base) {
                for (k in 0 until 3) if (!writeExt(0x3000 + k, (base shr (8 * k)).toInt())) { winBase = -1; throw DockException("the SPI window was refused") }
                winBase = base
            }
            readExt(0x4000 + (a and 0x3FFF).toInt(), n).copyInto(out, done)
            winT = SystemClock.uptimeMillis()
            done += n
            prog?.invoke(done)
        }
        return out
    }
    fun forgetWindow() { winBase = -1; pathCache.fill(-1) }

    /* ---------------- CECBridge block (DD) ---------------- */
    private fun crc16(d: ByteArray, from: Int, n: Int, c0: Int = 0): Int {
        var c = c0
        for (i in from until from + n) { c = c xor ((d[i].toInt() and 0xFF) shl 8); repeat(8) { c = if (c and 0x8000 != 0) ((c shl 1) xor 0x1021) and 0xFFFF else (c shl 1) and 0xFFFF } }
        return c
    }
    /** status byte (0x77 ok, 0x56 refused, 0x42 busy, 0x4E no space, 0x45 read back differs) or -1 (no answer / older Dock) */
    fun block(op: Int, p: ByteArray): Int {
        seq = (seq + 1) and 0xFF; if (seq == 0) seq = 1
        val n = p.size
        val h = byteArrayOf(op.toByte(), n.toByte(), (n shr 8).toByte(), seq.toByte(), 0xDD.toByte())
        var c = crc16(h, 0, 4); c = crc16(p, 0, n, c)
        val body = p + byteArrayOf((c shr 8).toByte(), c.toByte())
        repeat(5) {
            ble.flushIn(); ble.write(h)
            val k = ble.read1(1200)
            if (k == '!'.code) { SystemClock.sleep(300); return@repeat }
            if (k != '>'.code) { if (k == 0) return -1; SystemClock.sleep(300); return@repeat }
            ble.write(body)
            val r = ble.read(3, 1500L + n * 12000L / Ble.UART_BAUD + (if (op == 2) 600 else 0))
            if (r.size == 3 && (r[1].toInt() and 0xFF) == seq) {
                val st = r[0].toInt() and 0xFF
                if (st == 0x43) { SystemClock.sleep(120); return@repeat }
                return st
            }
            SystemClock.sleep(1600)                                  /* the radio drops a half block after 1.5 s */
        }
        return -1
    }

    /* ---------------- identity and live status ---------------- */
    class Info(val ident: String, val caps: Int, val dockVer: Int) {
        val dock get() = caps and 0x08 != 0
        val clock get() = caps and 0x10 != 0
        val bridge get() = caps and 0x20 != 0
    }
    fun hello(): Info {
        val b = readExt(0x1000, 40)
        val ident = String(b, Charsets.ISO_8859_1).substringBefore('\u0000').trim()
        val st = readExt(0x2000, 10)
        val pool = readExt(0x2100, 8)
        forgetWindow()
        return Info(ident, st[9].toInt() and 0xFF, pool[6].toInt() and 0xFF)
    }

    class Status(val f10: Long, val mode: Int, val ui: Int, val tx: Boolean, val s: Int, val sqOpen: Boolean, val vfoB: Boolean?)
    fun status(withVfo: Boolean): Status {
        val st = readExt(0x2000, 8)
        val e7 = cmd(byteArrayOf(0, 0, 0, 0, 0xE7.toByte()), 1, 800)
        var vfo: Boolean? = null
        if (withVfo) { val r = cmd(byteArrayOf(0x00, 0x55, 0, 0, 0xBB.toByte()), 2, 800); if (r.size == 2) vfo = (r[0].toInt() and 1) != 0 }
        val sq = if (e7.isNotEmpty()) (e7[0].toInt() and 0x80) == 0 else false
        return Status(u32(st, 0), st[4].toInt() and 0xFF, st[5].toInt() and 0xFF, st[6].toInt() != 0, st[7].toInt() and 0xFF, sq, vfo)
    }

    fun setFreq(f10: Long): Boolean {
        val b = ByteArray(4); var f = f10
        for (i in 3 downTo 0) { val lo = (f % 10).toInt(); f /= 10; val hi = (f % 10).toInt(); f /= 10; b[i] = ((hi shl 4) or lo).toByte() }
        return cmd1(b, 0x01, 1).size == 1
    }
    fun setMode(m: Int) = cmd1(byteArrayOf(m.toByte(), 0, 0, 0), 0x07, 1).size == 1
    fun vfoToggle() = cmd1(byteArrayOf(0, 0, 0, 0), 0x81, 1).size == 1

    /* ---------------- clock and position ---------------- */
    fun setClock(unixMs: Long) {
        val u = unixMs / 1000; val ms = (unixMs % 1000).toInt()
        for (k in 0 until 4) must(0x3400 + k, (u shr (8 * k)).toInt())
        must(0x3404, ms); must(0x3405, ms shr 8); must(0x3406, 0x54)
    }
    class Clock(val unix: Long, val ms: Int, val src: Int, val valid: Boolean, val age: Long)
    fun readClock(): Clock { val b = readExt(0x3400, 12); return Clock(u32(b, 0), u16(b, 4), b[6].toInt() and 0xFF, b[7].toInt() != 0, u32(b, 8)) }
    fun setPosition(lat: Double, lon: Double, alt: Int) {
        val la = Math.round(lat * 1e6).toInt(); val lo = Math.round(lon * 1e6).toInt()
        for (k in 0 until 4) must(0x3410 + k, la shr (8 * k))
        for (k in 0 until 4) must(0x3414 + k, lo shr (8 * k))
        must(0x3418, alt); must(0x3419, alt shr 8); must(0x341A, 0x50)
    }
    class Position(val lat: Double, val lon: Double, val alt: Int, val src: Int, val saved: Boolean, val unix: Long)
    fun readPosition(): Position {
        val b = readExt(0x3410, 16)
        return Position(s32(b, 0) / 1e6, s32(b, 4) / 1e6, (u16(b, 8).toShort()).toInt(), b[10].toInt() and 0xFF, b[11].toInt() != 0, u32(b, 12))
    }

    /* ---------------- app pool ---------------- */
    class Pool(val count: Int, val max: Int, val freeKb: Int, val totalKb: Int, val api: Int, val running: Int, val reservedKb: Int, val dock: Boolean)
    fun pool(): Pool {
        val s = readExt(0x2100, 12)
        return Pool(s[0].toInt() and 0xFF, s[1].toInt() and 0xFF, u16(s, 2), u16(s, 4), s[6].toInt() and 0xFF,
            if ((s[7].toInt() and 0xFF) == 255) -1 else s[7].toInt() and 0xFF, u16(s, 8), (s[10].toInt() and 0xFF) == 0xD0)
    }
    class App(val idx: Int, val state: Int, val kind: Int, val running: Boolean, val addr: Long, val image: Long, val span: Long) {
        var hdr: Cpk.Header? = null
        val name get() = hdr?.name ?: if (state == 1) "?" else "(free)"
    }
    fun apps(cache: MutableMap<String, Cpk.Header>, prog: (Int, Int) -> Unit): List<App> {
        val n = pool().count
        val v = ArrayList<App>()
        for (i in 0 until n) {
            val e = readExt(0x2110 + 16 * i, 16)
            val a = App(i, e[0].toInt() and 0xF, (e[0].toInt() and 0xFF) shr 4, e[3].toInt() != 0, u32(e, 4), u32(e, 8), u32(e, 12))
            if (a.state == 1) {
                val key = "${a.addr}:${a.image}:${a.span}"
                a.hdr = cache[key] ?: Cpk.parseHeader(readFlash(a.addr, 128))?.also { cache[key] = it }
            }
            v.add(a); prog(i + 1, n)
        }
        return v
    }
    fun stopApp() = must(13131, 0x45)
    fun runApp(idx: Int, entry: Int = 0) { must(0x3020, idx); if (entry > 0) must(0x3021, entry); must(13131, 0x58) }
    fun deleteApp(idx: Int) = writeExt(0x3020, idx) && writeExt(13131, 0x44)

    /** Install a CPK1 package by blocks: same name = update (its settings sector and data area kept), same role = replaced. */
    fun install(pkg: ByteArray, prog: (String, Int, Int) -> Unit): String {
        val h = Cpk.parseHeader(pkg) ?: throw DockException("not a Dock package (CPK1)")
        if (h.size < 256 || h.size > pkg.size || h.size > 0x40000) throw DockException("damaged package (size)")
        prog("checking the radio", 0, 1)
        val p0 = pool()
        if (p0.running >= 0) { stopApp(); SystemClock.sleep(1000) }
        val list = apps(HashMap()) { i, n -> prog("reading the app list", i, n) }
        val old = list.firstOrNull { it.state == 1 && it.hdr?.name.equals(h.name, true) }
        var cfg: ByteArray? = null; var data: ByteArray? = null
        old?.hdr?.let { oh ->
            var tail = al4k(oh.size.toLong())
            if (oh.cfgBytes > 0) { if (h.cfgBytes > 0) cfg = readFlash(old.addr + tail, 4096) { prog("saving the app's settings", it, 4096) }; tail += 4096 }
            val keep = minOf(oh.dataKb, h.dataKb) * 1024
            if (keep > 0) data = readFlash(old.addr + tail, keep) { prog("saving the app's data", it, keep) }
        }
        val del = ArrayList<Int>()
        if (old != null) del.add(old.idx)
        if (h.role != 0) list.filter { it.state == 1 && it !== old && it.hdr?.role == h.role && it.hdr?.kindCode == h.kindCode }.forEach { del.add(it.idx) }
        for (i in del.sortedDescending()) if (!deleteApp(i)) throw DockException("an old package could not be deleted (running?)")
        val span = al4k(h.size.toLong()) + (if (h.cfgBytes > 0) 4096 else 0) + h.dataKb * 1024L
        val kb = ((span + 1023) / 1024).toInt()
        must(0x3010, kb); must(0x3011, kb shr 8)
        val addr = u32(readExt(0x3014, 4), 0)
        if (addr == 0L) throw DockException("no free space for $kb KB - delete an app first")
        val total = span.toInt()
        var s = 0L
        while (s < span) { if (block(0x02, le32(addr + s)) != 0x77) throw DockException("erase refused at 0x${java.lang.Long.toHexString(addr + s)}"); s += 4096; prog("erasing", s.toInt(), total) }
        var done = 0
        fun program(at: Long, b: ByteArray, n: Int, what: String, firstLast: Boolean) {
            val order = ArrayList<Int>(); var o = 0; while (o < n) { order.add(o); o += 256 }
            if (firstLast && order.size > 1) { order.removeAt(0); order.add(0) }   /* the header page last: a broken install never reads as a package */
            for (off in order) {
                val k = minOf(256, n - off)
                done += k
                if ((off until off + k).all { b[it] == 0xFF.toByte() }) continue
                val st = block(0x01, le32(at + off) + b.copyOfRange(off, off + k))
                if (st != 0x77) throw DockException(if (st < 0) "no answer from the radio at 0x${java.lang.Long.toHexString(at + off)}" else "write refused at 0x${java.lang.Long.toHexString(at + off)} (${Integer.toHexString(st)})")
                prog(what, done, total)
            }
        }
        program(addr, pkg, h.size, "writing ${h.name}", true)
        var at = addr + al4k(h.size.toLong())
        if (h.cfgBytes > 0) { cfg?.let { program(at, it, 4096, "settings", false) }; at += 4096 }
        data?.let { program(at, it, it.size, "data", false) }
        forgetWindow()
        if (block(0x03, ByteArray(0)) != 0x77) return "${h.name} ${h.version} written, but the radio did not rescan (restart it)"
        log("install: ${h.name} ${h.version} at 0x${java.lang.Long.toHexString(addr)} ($kb KB)${if (old != null) ", settings and data kept" else ""}")
        return "${h.name} ${h.version}" + if (old != null) " (update: settings and data kept)" else ""
    }

    /* ---------------- disk0 ---------------- */
    class DiskFile(val id: Int, val type: Int, val param: Int, val rate: Int, val app: Int, val flags: Int, val utc: String, val size: Long, val stored: Long, val name: String)
    class Disk(val files: List<DiskFile>, val free: Long, val total: Long, val writing: Boolean)
    fun disk(prog: (Int, Int) -> Unit): Disk {
        val s = readExt(0x3500, 12)
        val n = u16(s, 0)
        val v = ArrayList<DiskFile>()
        for (i in 0 until n) {
            must(0x3510, i)
            val b = readExt(0x3510, 52)
            val utc = if ((b[8].toInt() and 0xFF) == 0xFF) "" else String.format("20%02d-%02d-%02d %02d:%02d", b[8], b[9], b[10], b[11], b[12])
            val f = DiskFile(u16(b, 0), b[2].toInt() and 0xFF, b[3].toInt() and 0xFF, u16(b, 4), b[6].toInt() and 0xFF, b[7].toInt() and 0xFF, utc,
                u32(b, 16), u32(b, 20), String(b, 24, 28, Charsets.ISO_8859_1).substringBefore('\u0000'))
            if (f.id != 0) v.add(f)
            prog(i + 1, n)
        }
        return Disk(v, u32(s, 2), u32(s, 6), s[10].toInt() != 0)
    }
    fun download(id: Int, size: Long, prog: (Int) -> Unit): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        must(0x3550, id); must(0x3551, id shr 8)
        var off = 0L; val last = IntArray(4) { -1 }
        while (off < size) {
            for (k in 0 until 4) { val v = ((off shr (8 * k)) and 0xFF).toInt(); if (last[k] != v) { must(0x3552 + k, v); last[k] = v } }
            val b = readExt(0x3556, 242)
            val c = u16(b, 0)
            if (c == 0) break
            out.write(b, 2, minOf(c, 240)); off += c
            prog(off.toInt())
        }
        return out.toByteArray()
    }
    fun upload(name: String, type: Int, d: ByteArray, prog: (Int) -> Unit) {
        val nm = name.take(27).toByteArray(Charsets.ISO_8859_1)
        val c = java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC"))
        val p = byteArrayOf(type.toByte(), 0, 0, (c.get(java.util.Calendar.YEAR) - 2000).toByte(), (c.get(java.util.Calendar.MONTH) + 1).toByte(),
            c.get(java.util.Calendar.DAY_OF_MONTH).toByte(), c.get(java.util.Calendar.HOUR_OF_DAY).toByte(), c.get(java.util.Calendar.MINUTE).toByte(), c.get(java.util.Calendar.SECOND).toByte()) + nm
        when (val st = block(0x10, p)) {
            0x77 -> {}
            0x42 -> throw DockException("the radio is writing another file (recording?)")
            0x4E -> throw DockException("disk0 is full")
            -1 -> throw DockException("this Dock firmware has no CECBridge transfer")
            else -> throw DockException("the radio refused the file (${Integer.toHexString(st)})")
        }
        var o = 0
        while (o < d.size) {
            val k = minOf(256, d.size - o)
            val st = block(0x11, d.copyOfRange(o, o + k))
            if (st != 0x77) throw DockException(if (st == 0x4E) "disk0 is full" else "write failed (${Integer.toHexString(st)})")
            o += k; prog(o)
        }
        if (block(0x12, ByteArray(0)) != 0x77) throw DockException("the file could not be closed")
        log("disk0: $name written (${d.size} B)")
    }
    fun deleteFile(name: String) { if (block(0x13, name.take(28).toByteArray(Charsets.ISO_8859_1)) != 0x77) throw DockException("not found") }

    /* ---------------- the radio's settings tree (0x3030 ..) ---------------- */
    class Node(val path: IntArray, val name: String, val type: Int, val n: Int, val cur: Int, val icon: Int, val label: String) {
        companion object { const val SUB = 0; const val OPT = 1; const val ACT = 2; const val EDIT = 3 }
    }
    private fun setPath(p: IntArray) {
        for (i in 0 until 4) { val v = if (i < p.size) p[i] else 0; if (pathCache[i] != v) { must(0x3030 + i, v); pathCache[i] = v } }
        if (pathCache[4] != p.size) { must(0x3034, p.size); pathCache[4] = p.size }
    }
    fun node(p: IntArray): Node {
        setPath(p)
        val b = readExt(0x3040, 52)
        return Node(p, cstr(b, 0, 24), b[24].toInt() and 0xFF, b[25].toInt() and 0xFF, b[26].toInt() and 0xFF, b[27].toInt() and 0xFF, cstr(b, 28, 24))
    }
    fun optionLabel(p: IntArray, opt: Int): String { setPath(p); must(0x3035, opt); return cstr(readExt(0x3080, 24), 0, 24) }
    fun choose(p: IntArray, opt: Int): Boolean { setPath(p); return writeExt(0x3036, opt) }
    class Meta(val flags: Int, val edit: Int, val maxLen: Int, val min: Int, val max: Int, val unit: String, val help: String)
    fun meta(p: IntArray): Meta {
        setPath(p)
        val b = readExt(0x3110, 108)
        return Meta(b[0].toInt() and 0xFF, b[1].toInt() and 0xFF, b[2].toInt() and 0xFF, s32(b, 4), s32(b, 8), cstr(b, 12, 6), cstr(b, 18, 90))
    }
    fun editText(p: IntArray): String { setPath(p); return cstr(readExt(0x30A0, 24), 0, 24) }
    fun storeText(p: IntArray, t: String): Boolean {
        setPath(p)
        val b = t.take(23).toByteArray(Charsets.ISO_8859_1)
        for (i in 0 until 24) must(0x30A0 + i, if (i < b.size) b[i].toInt() else 0)
        return writeExt(0x3037, 1)
    }
    fun runNode(p: IntArray): Boolean { setPath(p); return writeExt(0x3037, 2) }

    /* ---------------- QSO log, channels, radio log ---------------- */
    fun qsoLog(prog: (Int, Int) -> Unit): List<Qso> {
        val c = readExt(0x3300, 4); val n = u16(c, 0)
        val out = ArrayList<Qso>()
        var i = 0
        while (i < n) {
            val k = minOf(8, n - i)
            val b = readFlash(0x061000L + i * 32L, k * 32)
            for (j in 0 until k) Qso.parse(b, j * 32)?.let { out.add(it) }
            i += k; prog(i, n)
        }
        return out
    }
    fun clearQsoLog() = must(13131, 0x71)
    fun zone(z: Int, prog: (Int) -> Unit): List<Channel> {
        val b = readFlash(z * 99L * 32L, 99 * 32, prog)
        return (0 until 99).map { Channel(z * 99 + it + 1, b, it * 32) }
    }
    fun radioLog(): String {
        val t = u32(readExt(0x27F0, 4), 0)
        val n = minOf(t, 512L).toInt()
        if (n == 0) return ""
        val ring = readExt(0x2800, 512)
        val start = ((t - n) % 512).toInt()
        val b = ByteArray(n) { ring[(start + it) % 512] }
        return String(b, Charsets.ISO_8859_1)
    }
    fun readSwpc(): ByteArray = readFlash(0x2FF000, 32)
    fun writeSwpc(img: ByteArray, prog: (Int, Int) -> Unit) {
        val sz = img.size
        val st = block(0x02, le32(0x2FF000))
        if (st == 0x56) { upload("propmap.cpf", 2, img) { prog(it, sz) }; return }       /* an older Dock: the disk0 file */
        if (st != 0x77) throw DockException("forecast erase failed (${Integer.toHexString(st)})")
        var o = 256
        while (o < sz) { val k = minOf(256, sz - o); if (block(0x01, le32(0x2FF000L + o) + img.copyOfRange(o, o + k)) != 0x77) throw DockException("forecast write failed"); o += k; prog(o, sz) }
        if (block(0x01, le32(0x2FF000) + img.copyOfRange(0, minOf(256, sz))) != 0x77) throw DockException("forecast header write failed")
        prog(sz, sz)
        forgetWindow()
    }

    companion object {
        fun u16(b: ByteArray, o: Int) = (b[o].toInt() and 0xFF) or ((b[o + 1].toInt() and 0xFF) shl 8)
        fun u32(b: ByteArray, o: Int) = u16(b, o).toLong() or (u16(b, o + 2).toLong() shl 16)
        fun s32(b: ByteArray, o: Int) = u32(b, o).toInt()
        fun le32(v: Long) = byteArrayOf(v.toByte(), (v shr 8).toByte(), (v shr 16).toByte(), (v shr 24).toByte())
        fun le32(v: Int) = le32(v.toLong())
        fun al4k(v: Long) = (v + 0xFFF) and 0xFFF.inv().toLong()
        fun cstr(b: ByteArray, o: Int, n: Int): String { var k = 0; while (k < n && b[o + k] != 0.toByte() && b[o + k] != 0xFF.toByte()) k++; return String(b, o, k, Charsets.ISO_8859_1) }
        fun modeName(m: Int) = when (m) { 0x00 -> "LSB"; 0x01 -> "USB"; 0x02 -> "CW"; 0x03 -> "CWR"; 0x04 -> "AM"; 0x08 -> "FM"; 0x0A -> "DIG"; 0x0C -> "PKT"; 0x88 -> "FM-N"; else -> "?" }
    }
}
