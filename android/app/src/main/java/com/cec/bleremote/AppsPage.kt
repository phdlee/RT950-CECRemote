package com.cec.bleremote

/* AppsPage.kt - the radio's app pool (CAT 0x2100 summary, 0x2110 directory, the CPK1 headers through the SPI window): run, stop,
   delete, and install - a .cpk from the phone or the CEC App Store (the Manager's store: catalog.json, SHA-256 checked) - with the
   CECBridge blocks (no restart; an update keeps the app's settings and data, like the Manager). */

import android.view.View
import android.widget.LinearLayout
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

class AppsPage(private val a: MainActivity) : Page {
    private val u = a.u
    override val view: View
    private val list = u.col()
    private val sum = u.text("", 13f, C.SUB)
    private var apps: List<Dock.App> = emptyList()
    private var pool: Dock.Pool? = null
    val hdrCache = HashMap<String, Cpk.Header>()
    private var loaded = false

    init {
        val root = u.col(14)
        root.addView(u.title("Apps on the radio"))
        val r = u.row()
        r.addView(u.button("Refresh", Ui.B.SOFT) { refresh() }, u.wlp(1f, 0))
        r.addView(u.button("App Store", Ui.B.PRIMARY) { store() }, u.wlp(1f).apply { leftMargin = u.dp(8) })
        r.addView(u.button(".cpk file", Ui.B.GHOST) { fromFile() }, u.wlp(1f).apply { leftMargin = u.dp(8) })
        root.addView(r, u.lp(bottom = 10))
        root.addView(sum, u.lp(bottom = 8))
        root.addView(list)
        root.addView(u.text("Installing over Bluetooth takes about 1 minute per 20 KB. An update keeps the app's settings and data.", 12f, C.DIM).apply { setPadding(u.dp(4), u.dp(12), u.dp(4), 0) })
        view = u.scroll(root)
        loadCache(); render()
    }
    override fun onShow() { if (!loaded && a.link.online) refresh() }
    override fun onOnline() { loaded = false; if (view.isAttachedToWindow) refresh() }

    private fun loadCache() {
        try {
            val o = JSONObject(a.prefs.getString("hdrs", "{}")!!)
            for (k in o.keys()) { val h = o.getJSONObject(k)
                hdrCache[k] = Cpk.Header(h.getInt("size"), h.getLong("crc"), h.getString("name"), h.getString("ver"), h.getString("author"), h.getString("desc"), h.getInt("kc"), h.getInt("role"), h.getInt("cfg"), h.getInt("data")) }
        } catch (_: Exception) {}
    }
    private fun saveCache() {
        val o = JSONObject()
        for ((k, h) in hdrCache) o.put(k, JSONObject().put("size", h.size).put("crc", h.crc).put("name", h.name).put("ver", h.version).put("author", h.author).put("desc", h.desc)
            .put("kc", h.kindCode).put("role", h.role).put("cfg", h.cfgBytes).put("data", h.dataKb))
        a.prefs.edit().putString("hdrs", o.toString()).apply()
    }

    fun refresh(after: (() -> Unit)? = null) {
        a.link.job("Reading the app list", { j ->
            val p = j.dock.pool()
            val l = j.dock.apps(hdrCache) { i, n -> j.progress("Reading the app list", i, n) }
            p to l
        }, { (p, l) -> pool = p; apps = l; loaded = true; saveCache(); render(); after?.invoke() }, { a.toast(it) })
    }
    fun installed(name: String) = apps.firstOrNull { it.state == 1 && it.hdr?.name.equals(name, true) }
    fun runByName(name: String, done: (Boolean) -> Unit) {
        fun go() { val x = installed(name); if (x == null) { done(false); return }
            a.link.job(name, { j -> j.dock.runApp(x.idx) }, { done(true) }, { a.toast(it); done(false) }) }
        if (loaded) go() else refresh { go() }
    }

    private fun render() {
        list.removeAllViews()
        val p = pool
        sum.text = if (p == null) (if (a.link.online) "Reading…" else "Connect to the radio to see its apps.")
                   else "${apps.count { it.state == 1 }} packages · ${p.freeKb} KB free of ${p.totalKb} KB"
        for (x in apps.filter { it.state == 1 }.sortedBy { it.name.lowercase() }) {
            val h = x.hdr
            val kind = when (x.kind) { 1 -> "skin"; 2 -> "audio"; 3 -> "keyboard"; else -> "" }
            val sub = listOfNotNull(h?.author?.takeIf { it.isNotEmpty() }, kind.takeIf { it.isNotEmpty() }, "${(x.span + 1023) / 1024} KB", h?.desc?.takeIf { it.isNotEmpty() }).joinToString("  ·  ")
            list.addView(u.item("${x.name}  ${h?.version ?: ""}", sub, if (x.running) "running" else "", C.GREEN) { actions(x) })
        }
    }

    private fun actions(x: Dock.App) {
        val items = ArrayList<Pair<String, () -> Unit>>()
        items.add("Run on the radio" to { a.link.job(x.name, { j -> j.dock.runApp(x.idx) }, { a.toast("Started: ${x.name}"); refreshSoon() }, { a.toast(it) }) })
        if (x.running) items.add("Stop" to { a.link.job(x.name, { j -> j.dock.stopApp() }, { refreshSoon() }, { a.toast(it) }) })
        items.add("Delete…" to {
            u.confirm("Delete ${x.name}?", "The app, its settings and its data are removed from the radio.", "Delete", true) {
                a.link.job("Deleting", { j -> if (x.running) { j.dock.stopApp(); Thread.sleep(1000) }; j.dock.deleteApp(x.idx) },
                    { ok -> a.toast(if (ok) "Deleted" else "The radio refused (running?)"); refresh() }, { a.toast(it) })
            }
        })
        u.dialog().setTitle("${x.name} ${x.hdr?.version ?: ""}").setItems(items.map { it.first }.toTypedArray()) { _, w -> items[w].second() }.setNegativeButton("Close", null).show()
    }
    private fun refreshSoon() { a.ui.postDelayed({ refresh() }, 1200) }

    /* ---------------- install ---------------- */
    fun install(pkg: ByteArray, from: String) {
        val h = Cpk.parseHeader(pkg) ?: run { a.toast("Not a Dock package (CPK1)"); return }
        val old = installed(h.name)
        val msg = "${h.name} ${h.version} (${pkg.size / 1024} KB) from $from" + "\n" +
            (if (old != null) "Replaces ${old.hdr?.version ?: "?"} (settings and data kept)." else "New app.") + "\n" +
            "About ${maxOf(1, pkg.size / 300 / 60)} min over Bluetooth. A running app is stopped."
        u.confirm("Install on the radio", msg, "Install") {
            val t0 = System.currentTimeMillis()
            a.link.job("Installing ${h.name}", { j -> j.dock.install(pkg) { w, d, n -> j.progress(w, d, n) } }, { r ->
                a.log("installed $r in ${(System.currentTimeMillis() - t0) / 1000} s")
                a.toast("Installed: $r"); refresh()
            }, { a.toast("Install failed: $it"); refresh() })
        }
    }
    private fun fromFile() { a.openFile("*/*") { _, b, name -> install(b, name) } }

    private fun store() {
        val box = u.col(8)
        val st = u.text("Loading the store…", 13f, C.SUB).apply { setPadding(u.dp(8), u.dp(4), u.dp(8), u.dp(10)) }
        box.addView(st)
        val dlg = u.dialog().setTitle("CEC App Store").setView(u.scroll(box)).setNegativeButton("Close", null).create()
        dlg.show()
        Thread {
            try {
                val cat = JSONObject(String(http(STORE + "catalog.json?t=" + System.currentTimeMillis() / 60000)))
                val arr = cat.getJSONArray("apps")
                val items = (0 until arr.length()).map { arr.getJSONObject(it) }.filter { it.optString("cpk").isNotEmpty() }.sortedBy { it.optString("name").lowercase() }
                a.ui.post {
                    st.text = "${items.size} apps"
                    for (o in items) {
                        val name = o.optString("name"); val ver = o.optString("version")
                        val inst = installed(name)?.hdr?.version
                        val right = when { inst == null -> "Install"; inst == ver -> "Installed"; else -> "Update" }
                        box.addView(u.item("$name  $ver", o.optString("desc") + "  ·  ${o.optInt("size") / 1024} KB", right, if (inst == ver) C.SUB else C.ACC) {
                            dlg.dismiss(); download(o)
                        })
                    }
                }
            } catch (e: Exception) { a.ui.post { st.text = "The store could not be loaded: " + e.message } }
        }.start()
    }
    private fun download(o: JSONObject) {
        a.toast("Downloading ${o.optString("name")}…")
        Thread {
            try {
                val b = http(STORE + o.getString("cpk"))
                val sha = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { String.format("%02x", it) }
                if (!sha.equals(o.optString("sha256"), true)) throw Exception("checksum mismatch")
                a.ui.post { install(b, "App Store") }
            } catch (e: Exception) { a.ui.post { a.toast("Download failed: " + e.message) } }
        }.start()
    }
    companion object {
        const val STORE = "https://phdlee.github.io/RT950-AppStore/"
        fun http(url: String): ByteArray {
            val c = URL(url).openConnection() as HttpURLConnection
            c.connectTimeout = 15000; c.readTimeout = 30000; c.setRequestProperty("User-Agent", "CEC-Remote-Android")
            try { if (c.responseCode != 200) throw Exception("HTTP ${c.responseCode}"); return c.inputStream.use { it.readBytes() } } finally { c.disconnect() }
        }
    }
}
