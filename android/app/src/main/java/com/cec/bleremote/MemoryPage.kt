package com.cec.bleremote

/* MemoryPage.kt - the radio's 990 memory channels (10 zones x 99, SPI 0x000000, 32 bytes each: Cec.Core/Memory/Channel.cs),
   read a zone at a time through the CAT SPI window (~3 KB, a few seconds over Bluetooth) and kept on the phone.
   Writing channels needs the programming session (the radio restarts) - that stays with the Manager on the cable. */

import android.view.View
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import java.io.File

class MemoryPage(private val a: MainActivity) : Page {
    private val u = a.u
    override val view: View
    private val list = u.col()
    private val info = u.text("", 12.5f, C.SUB)
    private val zoneChips = ArrayList<android.widget.TextView>()
    private var zone = a.prefs.getInt("zone", 0)
    private val zones = HashMap<Int, List<Channel>>()

    init {
        val root = u.col(14)
        root.addView(u.title("Memory channels"))
        val zr = u.row()
        for (z in 0 until 10) {
            val c = u.chip("Zone ${z + 1}", z == zone) { select(z) }
            zoneChips.add(c); zr.addView(c, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { rightMargin = u.dp(6) })
        }
        root.addView(HorizontalScrollView(a).apply { isHorizontalScrollBarEnabled = false; addView(zr) }, u.lp(bottom = 10))
        val br = u.row()
        br.addView(u.button("Read from radio", Ui.B.PRIMARY) { read() }, u.wlp(1.4f, 0))
        br.addView(u.button("Export CSV", Ui.B.GHOST) { export() }, u.wlp(1f).apply { leftMargin = u.dp(8) })
        root.addView(br, u.lp(bottom = 8))
        root.addView(info, u.lp(bottom = 8))
        root.addView(list)
        view = u.scroll(root)
        load(zone); render()
    }

    private fun file(z: Int) = File(a.filesDir, "zone$z.bin")
    private fun load(z: Int) {
        val f = file(z)
        if (!f.exists()) return
        val b = f.readBytes(); if (b.size < 99 * 32) return
        zones[z] = (0 until 99).map { Channel(z * 99 + it + 1, b, it * 32) }
    }
    private fun select(z: Int) {
        zone = z; a.prefs.edit().putInt("zone", z).apply()
        zoneChips.forEachIndexed { i, t -> u.setChip(t, i == z) }
        if (zones[z] == null) load(z)
        render()
    }
    private fun read() {
        val z = zone
        a.link.job("Reading zone ${z + 1}", { j -> j.dock.zone(z) { j.progress("Reading zone ${z + 1}", it, 99 * 32) } }, { ch ->
            zones[z] = ch
            file(z).writeBytes(ch.flatMap { it.r.toList() }.toByteArray())
            a.prefs.edit().putLong("zoneT$z", System.currentTimeMillis()).apply()
            render()
        }, { a.toast(it) })
    }
    private fun render() {
        list.removeAllViews()
        val ch = zones[zone]
        if (ch == null) { info.text = "Not read yet: tap Read from radio."; return }
        val used = ch.filter { !it.empty }
        val t = a.prefs.getLong("zoneT$zone", 0)
        info.text = "${used.size} channels" + if (t > 0) "  ·  " + "read " + java.text.DateFormat.getDateTimeInstance().format(java.util.Date(t)) else ""
        if (used.isEmpty()) { list.addView(u.text("This zone is empty.", 14f, C.SUB)); return }
        for (c in used) {
            val sub = listOfNotNull(c.mod + if (c.narrow) "-N" else "", c.offsetText.takeIf { it.isNotEmpty() }?.let { "TX $it" },
                c.rxTone.takeIf { it.isNotEmpty() }?.let { "RX $it" }, c.txTone.takeIf { it.isNotEmpty() }?.let { "TX $it" }, "${c.power}").joinToString("  ·  ")
            list.addView(u.item("${c.inZone}.  ${c.name.ifEmpty { "-" }}", sub, Channel.mhz(c.rxF10)) { tuneTo(c) })
        }
    }
    private fun tuneTo(c: Channel) {
        u.confirm("Tune", "Set the radio's VFO to ${Channel.mhz(c.rxF10)} MHz (${c.name})?\nTones and offset are not copied: choose the channel on the radio for those.", "Tune") {
            if (!a.link.online) { a.toast("Not connected"); return@confirm }
            a.link.tune(c.rxF10); a.show(a.radio)
        }
    }
    private fun export() {
        for (z in 0 until 10) if (zones[z] == null) load(z)
        val all = (0 until 10).mapNotNull { zones[it] }.flatten()
        if (all.isEmpty()) { a.toast("Read a zone first"); return }
        a.saveFile("rt950_channels.csv", "text/csv", (Channel.CSV_HEADER + "\n" + all.joinToString("\n") { it.csv() } + "\n").toByteArray())
    }
}
