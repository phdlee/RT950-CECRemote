package com.cec.bleremote

/* SetupPage.kt - Setup: this app's own settings (the radio's settings are on the Radio Setup page). The automation they switch on
   lives in Auto.kt: find the radio and connect, the clock on a new connection, the HF forecast, HamClock's data, HamClock Light
   after an idle time. */

import android.view.View
import android.widget.LinearLayout

class SetupPage(private val a: MainActivity) : Page {
    private val u = a.u
    private val auto = a.auto
    override val view: View
    private val body = u.col()
    private val status = u.card()

    init {
        val root = u.col(14)
        root.addView(u.title("Setup"))
        root.addView(u.text("The settings of this app. Each automatic action runs once per connection and only when its switch is on.", 12.5f, C.SUB).apply { setPadding(u.dp(4), 0, u.dp(4), u.dp(8)) })
        root.addView(status, u.lp(bottom = 10))
        root.addView(body)
        view = u.scroll(root)
        auto.onChange = { a.ui.post { if (view.isAttachedToWindow) renderStatus() } }
        render()
    }
    override fun onShow() { render() }

    private fun toggle(key: String, title: String, sub: String): View {
        val v = auto.on(key)
        return u.item(title, sub, if (v) "ON" else "OFF", if (v) C.GREEN else C.DIM) { auto.set(key, !v); render() }
    }
    private fun choice(key: String, title: String, sub: String, values: IntArray, unit: String) {
        val cur = auto.num(key)
        body.addView(u.item(title, sub, "$cur $unit", C.ACC) {
            u.pick(title, values.map { "$it $unit" }, values.indexOf(cur).coerceAtLeast(0)) { i -> auto.setNum(key, values[i]); render() }
        })
    }

    private fun render() {
        body.removeAllViews()

        body.addView(u.section("Connection"))
        body.addView(toggle(Auto.K_CONNECT, "Find the radio and connect",
            "Looks for the radio you connected to last (its Bluetooth must be on) and connects; connects again when the link is lost. After you disconnect by hand it waits until you connect by hand."))

        body.addView(u.section("When the radio connects"))
        body.addView(toggle(Auto.K_CLOCK, "Send the time", "Sets the radio's clock from the phone once, when it first connects."))
        body.addView(toggle(Auto.K_FORECAST, "Register the HF forecast",
            "Downloads the NOAA 27-day outlook and writes it into the radio's forecast area when the radio's is older than the interval below. Only a complete, checked download is sent."))
        choice(Auto.K_FORECAST_DAYS, "Forecast interval", "Renew the radio's forecast when it is older than this", intArrayOf(1, 2, 3, 5, 7), "days")
        body.addView(toggle(Auto.K_HAMCLOCK, "Send HamClock data",
            "When HamClock is running on the radio (Link = Bluetooth), the phone supplies its data: space weather, DX spots, POTA, news. The radio's Bluetooth is only checked passively about once a minute."))
        body.addView(toggle(Auto.K_LIGHT, "Start HamClock Light when idle",
            "After an automatic connection, if the screen is not touched for the idle time and the radio is idle, HamClock Light is started on the radio (once per connection)."))
        choice(Auto.K_LIGHT_MIN, "Idle time", "Minutes without a touch before HamClock Light starts", intArrayOf(1, 2, 3, 5, 10, 15, 30), "min")

        body.addView(u.text("While HamClock's data link is active the radio's Bluetooth belongs to it: the other pages cannot talk to the radio until HamClock is closed on the radio or the link is stopped here.", 12f, C.DIM).apply { setPadding(u.dp(4), u.dp(12), u.dp(4), 0) })
        renderStatus()
    }

    private fun renderStatus() {
        status.removeAllViews()
        status.addView(u.section("Status"))
        val link = when {
            a.ble.state == Ble.State.READY && a.link.online -> "Connected to ${a.ble.deviceName}"
            a.ble.state == Ble.State.READY -> "Connected to ${a.ble.deviceName} (no CAT answer yet)"
            a.ble.state == Ble.State.CONNECTING -> "Connecting…"
            auto.scanning -> "Searching for the radio…"
            auto.suppressed -> "Not connected (auto-connect paused: you disconnected)"
            a.ble.state == Ble.State.LOST -> "Link lost" + if (auto.on(Auto.K_CONNECT)) ": searching again" else ""
            else -> "Not connected" + if (auto.on(Auto.K_CONNECT) && a.prefs.getString("addr", null) == null) " (connect to the radio once by hand first)" else ""
        }
        status.addView(u.text(link, 13.5f, C.TEXT))
        if (auto.relay.active) {
            status.addView(u.text("HamClock data: ${auto.relay.status}  ·  ${auto.relay.requests} requests", 13f, C.GREEN).apply { setPadding(0, u.dp(6), 0, 0) })
            status.addView(u.button("Stop the HamClock data link", Ui.B.DANGER) { auto.stopRelay() }, u.lp(top = 8))
        }
        val ev = auto.events()
        if (ev.isNotEmpty()) {
            status.addView(u.text("Recent automatic actions", 11.5f, C.SUB, true).apply { setPadding(0, u.dp(10), 0, u.dp(2)) })
            for (e in ev.take(6)) status.addView(u.text(e, 12f, C.SUB))
        }
    }
}
