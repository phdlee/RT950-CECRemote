package com.cec.bleremote

/* CEC Remote - the RT-950 Pro (Dock firmware) from an Android phone over the radio's own Bluetooth LE module.
   The phone talks the Dock's CAT (FT-817 + the CEC extension + the CECBridge blocks) like the CEC RT-950 Manager does on the cable:
   frequency / VFO / mode / S-meter, memory channels, the radio's settings tree, apps (list, run, stop, delete, install from the
   store or a file), disk0 files and SSTV pictures, the QSO log, the HF forecast, clock and position. The receiver's audio
   (Codec2, with the CEC BT Voice app on the radio) is a separate lab page. */

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.*

interface Page {
    val view: View
    fun onShow() {}
    fun onHide() {}
    fun onOnline() {}
}

@SuppressLint("MissingPermission")
class MainActivity : Activity() {
    lateinit var u: Ui
    val ui = Handler(Looper.getMainLooper())
    lateinit var ble: Ble
    lateinit var link: Link
    private val logLines = ArrayDeque<String>()
    var onLog: (() -> Unit)? = null
    val prefs by lazy { getSharedPreferences("cec", MODE_PRIVATE) }

    private lateinit var content: FrameLayout
    private lateinit var connPill: TextView
    private lateinit var busyBox: LinearLayout
    private lateinit var busyText: TextView
    private lateinit var busyBar: ProgressBar
    private val tabs = ArrayList<Pair<TextView, Page>>()
    private lateinit var tabScroll: HorizontalScrollView
    private var cur: Page? = null
    lateinit var radio: RadioPage
    lateinit var voice: VoicePage
    lateinit var auto: Auto

    fun log(m: String) {
        android.util.Log.i("CECRemote", m)
        ui.post {
            val t = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(java.util.Date())
            logLines.addFirst("$t  $m"); while (logLines.size > 300) logLines.removeLast(); onLog?.invoke()
        }
    }
    fun logText() = logLines.joinToString("\n")
    fun toast(m: String) { Toast.makeText(this, m, Toast.LENGTH_LONG).show() }

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        u = Ui(this)
        window.statusBarColor = C.BG; window.navigationBarColor = C.BAR
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        ble = Ble(this) { log(it) }
        link = Link(ble) { log(it) }
        auto = Auto(this)
        build()
        ble.onState = { st, why -> ui.post { bleState(st, why) } }
        link.onBusy = { what, done, total -> busy(what, done, total) }
        link.onOnline = { i, err ->
            if (i != null) { setPill(true, i.ident.replace("CECRT950ProBase", "RT-950 Pro").replace(" FT-817 CAT 1.0", "")); tabs.forEach { it.second.onOnline() } }
            else { setPill(false, "No answer"); if (!(auto.on(Auto.K_HAMCLOCK) && ble.state == Ble.State.READY)) toast(err ?: "") }
            auto.onOnline(i, err)
        }
        askPermissions()
        auto.start()
    }
    override fun onDestroy() { voice.stop(); auto.stopRelay(); link.quit(); ble.close(); super.onDestroy() }

    /** The time of the last touch on the screen (the idle timer of Setup > HamClock Light). */
    @Volatile var lastTouch = SystemClock.elapsedRealtime()
    override fun dispatchTouchEvent(ev: MotionEvent): Boolean { lastTouch = SystemClock.elapsedRealtime(); return super.dispatchTouchEvent(ev) }

    /** The HamClock data relay started or ended: the pill says so. */
    fun relayChanged() { if (auto.relay.active) setPill(true, "RT-950 Pro · HamClock") }

    /** Connect to a device; [byAuto] = found and connected by the Setup > Auto-connect search (not by the user). */
    fun connectDevice(d: BluetoothDevice, byAuto: Boolean) { auto.noteConnect(byAuto); ble.connect(d) }

    private fun build() {
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(C.BG) }
        /* top bar */
        val top = u.row().apply { setPadding(u.dp(18), u.dp(14), u.dp(14), u.dp(10)) }
        val brand = u.col()
        brand.addView(u.text("CEC Remote", 20f, C.TEXT, true).apply { letterSpacing = 0.02f })
        brand.addView(u.text("RT-950 Pro · Dock", 11.5f, C.SUB))
        top.addView(brand, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        connPill = u.text("", 13f, C.TEXT, true).apply { setPadding(u.dp(12), u.dp(8), u.dp(14), u.dp(8)); setOnClickListener { connectSheet() } }
        top.addView(connPill)
        root.addView(top)
        /* busy line */
        busyBox = u.col().apply { visibility = View.GONE; setPadding(u.dp(18), 0, u.dp(18), u.dp(6)) }
        val br = u.row()
        busyText = u.text("", 12.5f, C.AMBER)
        br.addView(busyText, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        br.addView(u.text("Stop", 12.5f, C.RED, true).apply { setPadding(u.dp(10), u.dp(2), 0, u.dp(2)); setOnClickListener { link.cancelJob() } })
        busyBox.addView(br)
        busyBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { max = 1000; progressTintList = android.content.res.ColorStateList.valueOf(C.AMBER) }
        busyBox.addView(busyBar, u.lp(h = u.dp(6), top = 4))
        root.addView(busyBox)
        content = FrameLayout(this)
        root.addView(content, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        /* bottom tabs */
        radio = RadioPage(this); voice = VoicePage(this)
        val pages = listOf(
            Triple("◎", "Radio", radio),
            Triple("☰", "Memory", MemoryPage(this)),
            Triple("⚙", "Radio Setup", RadioSetupPage(this)),
            Triple("▦", "Apps", AppsPage(this).also { AppsPageRef.page = it }),
            Triple("▣", "Disk", DiskPage(this)),
            Triple("✦", "Setup", SetupPage(this)),
            Triple("…", "More", MorePage(this)))
        /* seven tabs do not fit the width of a phone: the bar scrolls sideways (about five tabs are in view) */
        val bar = u.row().apply { setBackgroundColor(C.BAR); setPadding(0, u.dp(4), 0, u.dp(6)) }
        val tabW = (resources.displayMetrics.widthPixels / 5.2f).toInt()
        for ((icon, label, page) in pages) {
            val t = TextView(this).apply {
                text = "$icon\n$label"; textSize = 11f; gravity = Gravity.CENTER; setLineSpacing(0f, 1.1f)
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL); setPadding(0, u.dp(6), 0, u.dp(4))
                setOnClickListener { show(page) }
            }
            bar.addView(t, LinearLayout.LayoutParams(tabW, ViewGroup.LayoutParams.WRAP_CONTENT))
            tabs.add(t to page)
        }
        tabScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; setBackgroundColor(C.BAR); addView(bar) }
        root.addView(tabScroll)
        /* the app is drawn edge-to-edge (targetSdk 35): keep the UI clear of the system bars - the top bar clears the
           status bar and the tab bar clears the navigation bar (the 3-button bar), while its background extends under them */
        if (Build.VERSION.SDK_INT >= 30) root.setOnApplyWindowInsetsListener { v, insets ->
            val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            v.setPadding(bars.left, bars.top, bars.right, 0)
            tabScroll.setPadding(0, 0, 0, bars.bottom)
            WindowInsets.CONSUMED
        }
        setContentView(root)
        setPill(false, "Connect")
        show(radio)
    }

    fun show(p: Page) {
        if (cur === p) return
        cur?.onHide()
        content.removeAllViews()
        (p.view.parent as? ViewGroup)?.removeView(p.view)
        content.addView(p.view)
        cur = p
        for ((t, pg) in tabs) t.setTextColor(if (pg === p) C.ACC else C.DIM)
        tabs.firstOrNull { it.second === p }?.first?.let { t -> tabScroll.post { tabScroll.smoothScrollTo(t.left - (tabScroll.width - t.width) / 2, 0) } }
        p.onShow()
    }

    fun setPill(on: Boolean, s: String) {
        connPill.text = (if (on) "●  " else "○  ") + s
        connPill.setTextColor(if (on) C.GREEN else C.TEXT)
        connPill.background = u.ripple(u.round(if (on) Color.rgb(16, 46, 32) else C.CARD2, 20, if (on) Color.rgb(32, 92, 60) else C.LINE))
    }

    private fun busy(what: String?, done: Int, total: Int) {
        if (what == null) { busyBox.visibility = View.GONE; return }
        if (what == "hello" || what == "status") return
        busyBox.visibility = View.VISIBLE
        busyText.text = if (total > 0) "$what  ${done * 100 / total}%" else what
        busyBar.isIndeterminate = total <= 0
        if (total > 0) busyBar.progress = (done * 1000L / total).toInt()
    }

    private fun bleState(st: Ble.State, why: String) {
        auto.onBleState(st)
        when (st) {
            Ble.State.CONNECTING -> setPill(false, "Connecting…")
            Ble.State.READY -> { setPill(false, "Checking…"); prefs.edit().putString("addr", ble.deviceAddr).putString("name", ble.deviceName).apply(); link.hello() }
            Ble.State.LOST -> { link.offline(); setPill(false, "Disconnected"); voice.linkLost() }
            Ble.State.IDLE -> { link.offline(); setPill(false, "Connect") }
        }
    }

    /* ---------------- connecting ---------------- */
    fun askPermissions() {
        val need = ArrayList<String>()
        if (Build.VERSION.SDK_INT >= 31) { need.add(Manifest.permission.BLUETOOTH_SCAN); need.add(Manifest.permission.BLUETOOTH_CONNECT) }
        else need.add(Manifest.permission.ACCESS_FINE_LOCATION)
        val missing = need.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isNotEmpty()) requestPermissions(missing.toTypedArray(), 1)
    }
    private fun btOk(): Boolean {
        if (Build.VERSION.SDK_INT >= 31 && checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) { askPermissions(); return false }
        val ad = (getSystemService(BLUETOOTH_SERVICE) as BluetoothManager).adapter
        if (ad == null) { toast("This phone has no Bluetooth"); return false }
        if (!ad.isEnabled) { toast("Turn Bluetooth on"); return false }
        return true
    }
    fun connectSheet() {
        if (ble.state == Ble.State.READY || ble.state == Ble.State.CONNECTING) {
            u.confirm("Disconnect", "Disconnect from ${ble.deviceName}?", "Disconnect") { auto.manualDisconnect(); voice.stop(); auto.stopRelay(); ble.close() }
            return
        }
        if (!btOk()) return
        auto.cancelScan()
        val ad = (getSystemService(BLUETOOTH_SERVICE) as BluetoothManager).adapter
        val list = u.col(8)
        val hint = u.text("Scanning… the radio's Bluetooth must be on.", 13f, C.SUB).apply { setPadding(u.dp(8), u.dp(4), u.dp(8), u.dp(10)) }
        list.addView(hint)
        val radios = u.col(); val others = u.col()                  /* the radio's module ("walkie-talkie", FFE0) on top; rows never move under a finger */
        list.addView(radios); list.addView(u.section("Other devices")); list.addView(others)
        val dlg = u.dialog().setTitle("Choose the radio").setView(u.scroll(list)).setNegativeButton("Close", null).create()
        val seen = HashSet<String>()
        val cb = object : ScanCallback() {
            override fun onScanResult(type: Int, r: ScanResult) {
                val d = r.device; val name = r.scanRecord?.deviceName ?: d.name ?: return
                if (!seen.add(d.address)) return
                val uart = r.scanRecord?.serviceUuids?.any { it.uuid == Ble.SVC } == true || name.contains("walkie", true)
                ui.post {
                    (if (uart) radios else others).addView(u.item(name, d.address, "${r.rssi} dBm", if (uart) C.GREEN else C.SUB) {
                        try { ad.bluetoothLeScanner?.stopScan(this) } catch (_: Exception) {}
                        dlg.dismiss(); connectDevice(d, false)
                    })
                }
            }
        }
        dlg.setOnDismissListener { try { ad.bluetoothLeScanner?.stopScan(cb) } catch (_: Exception) {} }
        dlg.show()
        ad.bluetoothLeScanner?.startScan(null, ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), cb)
        ui.postDelayed({ try { ad.bluetoothLeScanner?.stopScan(cb) } catch (_: Exception) {}; if (dlg.isShowing) hint.text = "Tap the radio (green = UART module)." }, 12000)
    }

    /* ---------------- files (SAF) ---------------- */
    private val results = HashMap<Int, (Intent?) -> Unit>()
    private var reqN = 100
    fun forResult(i: Intent, cb: (Intent?) -> Unit) {
        val n = reqN++; results[n] = cb
        try { startActivityForResult(i, n) } catch (e: Exception) { results.remove(n); toast(e.message ?: "") }
    }
    @Deprecated("plain Activity")
    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        val cb = results.remove(req) ?: return
        cb(if (res == RESULT_OK) data ?: Intent() else null)
    }
    fun openFile(mime: String, cb: (Uri, ByteArray, String) -> Unit) {
        forResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(mime)) { it?.data?.let { uri ->
            try { val b = contentResolver.openInputStream(uri)!!.use { s -> s.readBytes() }; cb(uri, b, displayName(uri)) } catch (e: Exception) { toast(e.message ?: "") }
        } }
    }
    fun saveFile(name: String, mime: String, data: ByteArray) {
        forResult(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(mime).putExtra(Intent.EXTRA_TITLE, name)) { it?.data?.let { uri ->
            try { contentResolver.openOutputStream(uri)!!.use { s -> s.write(data) }; toast("Saved" + ": $name") } catch (e: Exception) { toast(e.message ?: "") }
        } }
    }
    fun displayName(uri: Uri): String {
        contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) return c.getString(0) ?: "" }
        return uri.lastPathSegment ?: "file"
    }

    @Deprecated("plain Activity")
    override fun onBackPressed() { if (cur !== radio) show(radio) else @Suppress("DEPRECATION") super.onBackPressed() }
}
