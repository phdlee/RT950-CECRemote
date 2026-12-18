package com.cec.bleremote

/* Auto.kt - the app's own automation (the Setup page): find the radio's Bluetooth and connect, set the radio's clock on a new
   connection, register the NOAA HF forecast when the radio's is old, send HamClock's data while HamClock runs on the radio, and
   start HamClock Light after an idle time. Everything is conservative with the radio's slow Bluetooth: nothing is polled; the
   only regular look is a passive scan of the unread bytes for HamClock's "$HQ,HELLO" about once a minute. */

import android.Manifest
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.pm.PackageManager
import android.location.LocationManager
import android.os.SystemClock
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

class Auto(private val a: MainActivity) {
    companion object {
        const val K_CONNECT = "auto_connect"
        const val K_CLOCK = "auto_clock"
        const val K_FORECAST = "auto_forecast"
        const val K_FORECAST_DAYS = "auto_forecast_days"
        const val K_HAMCLOCK = "auto_hamclock"
        const val K_LIGHT = "auto_light"
        const val K_LIGHT_MIN = "auto_light_min"
        const val HELLO = "\$HQ,HELLO"
    }

    fun on(k: String) = a.prefs.getBoolean(k, k == K_CONNECT)
    fun set(k: String, v: Boolean) { a.prefs.edit().putBoolean(k, v).apply() }
    fun num(k: String) = a.prefs.getInt(k, if (k == K_FORECAST_DAYS) 3 else 5)
    fun setNum(k: String, v: Int) { a.prefs.edit().putInt(k, v).apply() }

    val relay = HcRelay(a.ble) { a.log(it) }
    @Volatile var scanning = false; private set
    private var suppress = false                    /* the user disconnected by hand: no auto-connect until they connect by hand */
    private var connByAuto = false
    private var connectedAt = 0L
    private var clockDone = false; private var forecastDone = false; private var lightDone = false
    private var lastScanEnd = 0L; private var lastPeek = 0L; private var lastDetect = 0L
    private var detecting = false
    private val history = ArrayDeque<String>()
    var onChange: (() -> Unit)? = null

    fun events(): List<String> = history.toList()
    private fun note(m: String) {
        a.log("auto: $m")
        val t = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
        history.addFirst("$t  $m"); while (history.size > 12) history.removeLast()
        onChange?.invoke()
    }

    private val tickRun = object : Runnable {
        override fun run() { try { tick() } catch (e: Exception) { a.log("auto: ${e.message}") }; a.ui.postDelayed(this, 5000) }
    }
    fun start() {
        relay.onChange = { a.ui.post { a.relayChanged(); onChange?.invoke() } }
        a.link.onPollFail = { pollFailed() }
        a.ui.postDelayed(tickRun, 800)
    }

    /* ---------------- connection ---------------- */
    fun noteConnect(byAuto: Boolean) { connByAuto = byAuto; if (!byAuto) suppress = false }
    fun manualDisconnect() { suppress = true; stopScan(); onChange?.invoke() }
    val suppressed get() = suppress

    private fun btReady(): Boolean {
        val need = if (android.os.Build.VERSION.SDK_INT >= 31) android.Manifest.permission.BLUETOOTH_SCAN else Manifest.permission.ACCESS_FINE_LOCATION
        if (a.checkSelfPermission(need) != PackageManager.PERMISSION_GRANTED) return false
        if (android.os.Build.VERSION.SDK_INT >= 31 && a.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) return false
        val ad = (a.getSystemService(android.content.Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter
        return ad != null && ad.isEnabled
    }

    private var scanCb: ScanCallback? = null
    fun cancelScan() = stopScan()
    private fun stopScan() {
        val cb = scanCb ?: return
        scanCb = null
        try { (a.getSystemService(android.content.Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter.bluetoothLeScanner?.stopScan(cb) } catch (_: Exception) {}
        scanning = false; lastScanEnd = SystemClock.elapsedRealtime()
        if (a.ble.state == Ble.State.IDLE || a.ble.state == Ble.State.LOST) a.setPill(false, if (a.ble.state == Ble.State.LOST) "Disconnected" else "Connect")
    }

    @android.annotation.SuppressLint("MissingPermission")
    private fun scan() {
        val saved = a.prefs.getString("addr", null)
        if (saved == null) return                            /* connect to a radio by hand once: this one is then found and connected automatically */
        val ad = (a.getSystemService(android.content.Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter
        val sc = ad.bluetoothLeScanner ?: return
        scanning = true
        a.setPill(false, "Searching…")
        val cb = object : ScanCallback() {
            override fun onScanResult(type: Int, r: ScanResult) {
                if (r.device.address != saved || scanCb !== this) return
                a.ui.post {
                    if (scanCb !== this) return@post
                    stopScan()
                    if (a.ble.state == Ble.State.IDLE || a.ble.state == Ble.State.LOST) {
                        note("found ${r.scanRecord?.deviceName ?: r.device.name ?: saved} (${r.rssi} dBm): connecting")
                        a.connectDevice(r.device, true)
                    }
                }
            }
            override fun onScanFailed(code: Int) { a.ui.post { if (scanCb === this) { a.log("auto: scan failed ($code)"); stopScan() } } }
        }
        scanCb = cb
        try { sc.startScan(null, ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_BALANCED).build(), cb) } catch (e: Exception) { a.log("auto: ${e.message}"); scanCb = null; scanning = false; return }
        a.ui.postDelayed({ if (scanCb === cb) stopScan() }, 6000)
    }

    /* ---------------- the radio's state ---------------- */
    fun onBleState(st: Ble.State) {
        when (st) {
            Ble.State.READY -> {
                clockDone = false; forecastDone = false; lightDone = false; detecting = false
                connectedAt = SystemClock.elapsedRealtime(); lastPeek = connectedAt
                stopScan()
            }
            Ble.State.LOST, Ble.State.IDLE -> { relay.stop(); a.link.hcOwnsPipe = false; a.link.pollPaused = false; if (st == Ble.State.IDLE) connByAuto = false }
            else -> {}
        }
        onChange?.invoke()
    }

    /** The Dock answered (info) or did not (err): the once-per-connection actions. */
    fun onOnline(i: Dock.Info?, err: String?) {
        if (i == null) { if (on(K_HAMCLOCK) && !relay.active) detectAfterFail(); return }
        if (on(K_CLOCK) && !clockDone && i.clock) {
            clockDone = true
            a.link.job("Clock", { j -> j.dock.setClock(System.currentTimeMillis()); j.dock.readClock() },
                { c -> note("the radio's clock was set from the phone (now ${String.format(Locale.US, "%+.1f", (c.unix * 1000 + c.ms - System.currentTimeMillis()) / 1000.0)} s)") },
                { note("clock: $it") })
        }
        if (on(K_FORECAST) && !forecastDone) { forecastDone = true; forecastCheck() }
    }

    /* ---------------- forecast ---------------- */
    private fun quietLocation(): android.location.Location? {
        if (a.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) return null
        val lm = a.getSystemService(LocationManager::class.java)
        return listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER).mapNotNull { try { lm.getLastKnownLocation(it) } catch (_: Exception) { null } }.maxByOrNull { it.time }
    }

    fun forecastCheck() {
        val days = num(K_FORECAST_DAYS)
        a.link.job("Forecast", { j -> Swpc.header(j.dock.readSwpc()) to j.dock.readPosition() }, { (h, p) ->
            val age = if (h == null) Long.MAX_VALUE else System.currentTimeMillis() / 1000 - h.first
            if (h != null && age in 0 until days * 86400L) { note("forecast on the radio is ${age / 3600} h old: nothing to do"); return@job }
            note(if (h == null) "the radio has no forecast: getting one" else "the radio's forecast is ${age / 86400} days old: getting a new one")
            Thread {
                try {
                    val txt = String(AppsPage.http(Swpc.URL))
                    val d = Swpc.parse(txt)
                    if (d.size < 20) throw Exception("the NOAA outlook is incomplete (${d.size} days): not sent")
                    val now = System.currentTimeMillis()
                    if (abs(d[0].utcMs - now) > 10 * 86400_000L) throw Exception("the NOAA outlook is out of date: not sent")
                    var lat = p.lat; var lon = p.lon
                    if (lat == 0.0 && lon == 0.0) { val l = quietLocation() ?: throw Exception("no position (the radio has none; allow the phone's location or set the position in More > Clock & position)"); lat = l.latitude; lon = l.longitude }
                    val img = Swpc.build(d, lat, lon, Maidenhead.grid(lat, lon), now)
                    a.ui.post {
                        a.link.job("Sending the forecast", { j -> j.dock.writeSwpc(img) { x, n -> j.progress("Sending the forecast", x, n) }; Swpc.header(j.dock.readSwpc()) }, { hh ->
                            if (hh != null && hh.first == now / 1000) note("HF forecast registered on the radio (${d.size} days, ${img.size} B)")
                            else note("the forecast was written but the radio's copy does not check out")
                        }, { note("forecast: $it") })
                    }
                } catch (e: Exception) { a.ui.post { note("forecast: ${e.message}") } }
            }.start()
        }, { note("forecast: $it") })
    }

    /* ---------------- HamClock data ---------------- */
    private fun startRelay() {
        if (relay.active || a.ble.state != Ble.State.READY) return
        a.link.pollPaused = false
        a.link.hcOwnsPipe = true
        note("HamClock is running on the radio: sending its data")
        a.setPill(true, "RT-950 Pro · HamClock")
        relay.start {
            a.ui.post {
                a.link.hcOwnsPipe = false; a.ble.flushIn()
                note("HamClock data link ended")
                if (a.ble.state == Ble.State.READY) a.link.hello()
                a.relayChanged()
            }
        }
    }
    fun stopRelay() { relay.stop() }

    /** The hello got no CAT answer: with HamClock on the radio's Bluetooth that is expected. Listen for its HELLO for a few seconds. */
    private fun detectAfterFail() {
        if (detecting || relay.active) return
        detecting = true
        Thread {
            var found = false
            val end = SystemClock.uptimeMillis() + 10000
            while (SystemClock.uptimeMillis() < end && a.ble.state == Ble.State.READY && !found) { found = a.ble.peekHas(HELLO); if (!found) Thread.sleep(500) }
            a.ui.post { detecting = false; if (found && on(K_HAMCLOCK) && !a.link.online) startRelay() }
        }.start()
    }

    /** The status poll got no answer three times: listen quietly for HamClock (poll paused) instead of hammering the radio. */
    private fun pollFailed() {
        if (!on(K_HAMCLOCK) || relay.active || detecting || a.ble.state != Ble.State.READY) return
        val now = SystemClock.elapsedRealtime()
        if (now - lastDetect < 60000) return
        lastDetect = now; detecting = true; a.link.pollPaused = true
        Thread {
            var found = false
            val end = SystemClock.uptimeMillis() + 8000
            while (SystemClock.uptimeMillis() < end && a.ble.state == Ble.State.READY && !found) { found = a.ble.peekHas(HELLO); if (!found) Thread.sleep(500) }
            a.ui.post { detecting = false; a.link.pollPaused = false; if (found && on(K_HAMCLOCK)) startRelay() }
        }.start()
    }

    /* ---------------- the 5 s tick ---------------- */
    private fun tick() {
        val now = SystemClock.elapsedRealtime()
        val st = a.ble.state

        /* find the radio and connect */
        if (on(K_CONNECT) && !suppress && !scanning && (st == Ble.State.IDLE || st == Ble.State.LOST) && now - lastScanEnd > 12000 && btReady()) scan()

        if (st != Ble.State.READY) return
        if (a.link.voiceOwnsPipe) return

        /* HamClock on the radio: one passive look a minute (the bytes it sent since the last look) */
        if (on(K_HAMCLOCK) && !relay.active && !detecting && !a.link.busy && now - lastPeek >= 60000) {
            lastPeek = now
            if (a.ble.peekHas(HELLO)) startRelay() else a.ble.flushIn()
        }

        /* HamClock Light after an idle time (only after an automatic connection, once per connection) */
        if (on(K_LIGHT) && !lightDone && connByAuto && a.link.online && !relay.active && !a.link.busy) {
            val idle = now - maxOf(a.lastTouch, connectedAt)
            if (idle >= num(K_LIGHT_MIN) * 60_000L) { lightDone = true; launchLight() }
        }
    }

    private fun launchLight() {
        val cache = AppsPageRef.page?.hdrCache ?: HashMap()
        a.link.job("HamClock Light", { j ->
            val st = j.dock.readExt(0x2000, 8)
            val pool = j.dock.pool()
            if (pool.running >= 0) "the radio is running an app"
            else if ((st[5].toInt() and 0xFF) != 0 || st[6].toInt() != 0) "the radio is in use (menu or transmitting)"
            else {
                val x = j.dock.apps(cache) { _, _ -> }.firstOrNull { it.state == 1 && it.hdr?.name.equals("HamClock Light", true) }
                if (x == null) "HamClock Light is not installed on the radio"
                else { j.dock.runApp(x.idx); "" }
            }
        }, { r -> if (r.isEmpty()) note("HamClock Light started on the radio (no activity for ${num(K_LIGHT_MIN)} min)") else note("HamClock Light not started: $r") },
            { note("HamClock Light: $it") })
    }
}
