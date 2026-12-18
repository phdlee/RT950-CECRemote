package com.cec.bleremote

/* RadioSetupPage.kt - Radio Setup: the radio's own settings tree over CAT (0x3030.. path, 0x3040 node, 0x3080 option labels, 0x3110 meta, 0x30A0 an
   editor's text; Manager > Radio setup): every change is made as from the radio's menu (and saved by the radio). Read one level
   at a time, cached until Refresh. */

import android.view.View
import android.widget.LinearLayout

class RadioSetupPage(private val a: MainActivity) : Page {
    private val u = a.u
    override val view: View
    private val list = u.col()
    private val crumb = u.text("", 13f, C.SUB)
    private val back: android.widget.TextView
    private var path = IntArray(0)
    private val names = ArrayList<String>()
    private val cache = HashMap<String, List<Dock.Node>>()
    private val texts = HashMap<String, String>()
    private var loaded = false

    init {
        val root = u.col(14)
        root.addView(u.title("Radio Setup"))
        val r = u.row()
        back = u.button("← " + "Back", Ui.B.SOFT) { up() }
        r.addView(back, u.wlp(1f, 0))
        r.addView(u.button("Refresh", Ui.B.GHOST) { cache.remove(key(path)); open(path) }, u.wlp(1f).apply { leftMargin = u.dp(8) })
        root.addView(r, u.lp(bottom = 8))
        root.addView(crumb, u.lp(bottom = 8))
        root.addView(list)
        root.addView(u.text("Changes are made as from the radio's own menu and saved by the radio. Items that open a sheet run on the radio's screen.", 12f, C.DIM).apply { setPadding(u.dp(4), u.dp(12), u.dp(4), 0) })
        view = u.scroll(root)
        render()
    }
    private fun key(p: IntArray) = p.joinToString(".")
    override fun onShow() { if (!loaded && a.link.online) open(IntArray(0)) }
    override fun onOnline() { cache.clear(); loaded = false; if (view.isAttachedToWindow) open(IntArray(0)) }

    private fun up() { if (path.isEmpty()) return; path = path.copyOf(path.size - 1); if (names.isNotEmpty()) names.removeAt(names.size - 1); open(path) }

    private fun open(p: IntArray) {
        path = p
        val k = key(p)
        if (cache[k] != null) { render(); return }
        a.link.job("Reading the settings", { j ->
            val me = j.dock.node(p)
            val out = ArrayList<Dock.Node>()
            for (i in 0 until minOf(me.n, 60)) {
                val c = j.dock.node(p + i)
                if (c.type == Dock.Node.EDIT) texts[key(c.path)] = j.dock.editText(c.path)
                out.add(c); j.progress("Reading the settings", i + 1, me.n)
            }
            out
        }, { l -> cache[k] = l; loaded = true; render() }, { a.toast(it) })
    }

    private fun render() {
        list.removeAllViews()
        back.visibility = if (path.isEmpty()) View.INVISIBLE else View.VISIBLE
        crumb.text = (listOf("Radio Setup") + names).joinToString("  ›  ")
        val l = cache[key(path)]
        if (l == null) { list.addView(u.text(if (a.link.online) "Reading…" else "Connect to the radio to see its settings.", 14f, C.SUB)); return }
        for (n in l) {
            val right = when (n.type) { Dock.Node.SUB -> "›"; Dock.Node.OPT -> n.label; Dock.Node.EDIT -> texts[key(n.path)] ?: ""; else -> "▶" }
            val sub = when (n.type) { Dock.Node.SUB -> "${n.n} items"; Dock.Node.ACT -> "runs on the radio"; else -> "" }
            list.addView(u.item(n.name, sub, right, if (n.type == Dock.Node.SUB) C.SUB else C.ACC) { tap(n) })
        }
    }

    private fun tap(n: Dock.Node) {
        when (n.type) {
            Dock.Node.SUB -> { names.add(n.name); open(n.path) }
            Dock.Node.OPT -> a.link.job(n.name, { j ->
                val m = j.dock.meta(n.path)
                val labels = (0 until n.n).map { j.progress(n.name, it, n.n); j.dock.optionLabel(n.path, it) }
                m to labels
            }, { (m, labels) ->
                if (m.flags and 4 != 0) { runIt(n, m.help); return@job }
                u.pick(n.name, labels, n.cur) { opt ->
                    a.link.job(n.name, { j -> val ok = j.dock.choose(n.path, opt); ok to j.dock.node(n.path) }, { (ok, nn) ->
                        if (!ok) a.toast("The radio refused it")
                        replace(nn)
                    }, { a.toast(it) })
                }
            }, { a.toast(it) })
            Dock.Node.EDIT -> a.link.job(n.name, { j -> j.dock.meta(n.path) to j.dock.editText(n.path) }, { (m, t) ->
                val hint = if (m.edit == 1) "${m.min} .. ${m.max} ${m.unit}" else "up to ${m.maxLen} characters"
                val title = n.name + if (m.help.isNotEmpty()) "\n" + m.help else ""
                u.input(title, hint, t, false) { v ->
                    a.link.job(n.name, { j -> val ok = j.dock.storeText(n.path, v); texts[key(n.path)] = j.dock.editText(n.path); ok }, { ok ->
                        if (!ok) a.toast("The radio did not take that value")
                        render()
                    }, { a.toast(it) })
                }
            }, { a.toast(it) })
            else -> a.link.job(n.name, { j -> j.dock.meta(n.path) }, { m -> runIt(n, m.help) }, { a.toast(it) })
        }
    }
    private fun runIt(n: Dock.Node, help: String) {
        u.confirm(n.name, (if (help.isNotEmpty()) help + "\n\n" else "") + "This opens on the radio's screen. Continue there.", "Open on radio") {
            a.link.job(n.name, { j -> j.dock.runNode(n.path) }, { ok -> if (!ok) a.toast("The radio refused it (transmitting / another app?)") }, { a.toast(it) })
        }
    }
    private fun replace(nn: Dock.Node) {
        val k = key(path); val l = cache[k] ?: return
        cache[k] = l.map { if (key(it.path) == key(nn.path)) nn else it }
        render()
    }
}
