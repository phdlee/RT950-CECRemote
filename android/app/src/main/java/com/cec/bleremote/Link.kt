package com.cec.bleremote

/* Link.kt - one worker thread owns the radio link: jobs run one at a time (the Dock's CAT is not re-entrant), the live status is
   polled while nothing else runs, and the dial's frequency is sent as soon as the link is free (the newest one only).
   While the voice lab runs, the pipe belongs to the CEC BT Voice app's frames (VoicePage.kt) and the worker stays quiet. */

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import java.util.concurrent.LinkedBlockingDeque
import java.util.concurrent.TimeUnit

class CancelledException : Exception("cancelled")

class Link(val ble: Ble, private val log: (String) -> Unit) {
    val dock = Dock(ble, log)
    private val ui = Handler(Looper.getMainLooper())
    private val q = LinkedBlockingDeque<Runnable>()
    @Volatile var info: Dock.Info? = null; private set
    @Volatile var status: Dock.Status? = null; private set
    @Volatile var pollWanted = false
    @Volatile var voiceOwnsPipe = false
    @Volatile var hcOwnsPipe = false                            /* the HamClock data relay (HamClock.kt) owns the pipe */
    @Volatile var pollPaused = false                            /* the automation listens for HamClock: no status polling meanwhile */
    @Volatile var busy = false; private set
    @Volatile private var pendingF10 = 0L
    @Volatile private var pendingMode = -1
    @Volatile private var cancel = false
    var onStatus: ((Dock.Status) -> Unit)? = null
    var onBusy: ((String?, Int, Int) -> Unit)? = null           /* label (null = idle), done, total */
    var onOnline: ((Dock.Info?, String?) -> Unit)? = null      /* online / failed reason */
    var onPollFail: (() -> Unit)? = null                        /* the status poll got no answer three times (HamClock may own the radio's Bluetooth) */
    private var pollN = 0; private var lastVfo: Boolean? = null
    private var fails = 0

    inner class Job(private val label: String) {
        fun progress(what: String, done: Int, total: Int) {
            if (cancel) throw CancelledException()
            ui.post { onBusy?.invoke(what, done, total) }
        }
        fun check() { if (cancel) throw CancelledException() }
        val dock get() = this@Link.dock
        val title get() = label
    }

    init { Thread({ loop() }, "radio-link").apply { isDaemon = true; start() } }

    val online get() = info != null && ble.state == Ble.State.READY

    fun <T> job(label: String, work: (Job) -> T, done: (T) -> Unit = {}, fail: ((String) -> Unit)? = null) {
        q.add(Runnable {
            if (!online && label != "hello") { ui.post { fail?.invoke("Not connected") }; return@Runnable }
            if (hcOwnsPipe && label != "hello") { ui.post { fail?.invoke("HamClock is running on the radio and its data link is active: exit HamClock on the radio (or stop the relay in Setup) first") }; return@Runnable }
            cancel = false; busy = true
            ui.post { onBusy?.invoke(label, 0, 0) }
            try {
                val r = work(Job(label))
                ui.post { done(r) }
            } catch (e: CancelledException) {
                dock.forgetWindow(); ble.flushIn()
                log("$label: cancelled"); ui.post { fail?.invoke("Cancelled") }
            } catch (e: Exception) {
                dock.forgetWindow()
                log("$label: ${e.message}"); ui.post { fail?.invoke(e.message ?: e.toString()) }
            } finally {
                busy = false; ui.post { onBusy?.invoke(null, 0, 0) }
            }
        })
    }
    fun cancelJob() { cancel = true }
    fun tune(f10: Long) { pendingF10 = f10 }
    fun mode(m: Int) { pendingMode = m }

    /** After the BLE link is ready: is it a Dock answering CAT? The radio may still be in CEC BT Voice (BYE). */
    fun hello() {
        info = null
        job("hello", { j ->
            var i: Dock.Info? = null
            for (t in 0 until 3) {
                try { i = j.dock.hello(); break } catch (e: DockException) {
                    log("hello: no CAT answer (${t + 1}): BYE, then again")
                    ble.write(byteArrayOf(0xA7.toByte(), 0x5C, 0x02, 0x00, 0x02))        /* CEC BT Voice: back to CAT */
                    SystemClock.sleep(1500); ble.flushIn()
                }
            }
            i ?: throw DockException("The radio does not answer CAT on Bluetooth (radio: Setting > CAT on Bluetooth)")
        }, { i -> info = i; log("radio: ${i.ident}, Dock API ${i.dockVer}, caps 0x${Integer.toHexString(i.caps)}"); onOnline?.invoke(i, null) },
            { e -> onOnline?.invoke(null, e) })
    }
    fun offline() { info = null; status = null; q.clear() }

    @Volatile private var quit = false
    fun quit() { quit = true; cancel = true }
    private fun loop() {
        while (!quit) {
            val r = q.poll(60, TimeUnit.MILLISECONDS)
            if (r != null) { r.run(); continue }
            if (!online || voiceOwnsPipe || hcOwnsPipe || pollPaused) continue
            try {
                val f = pendingF10
                if (f != 0L) { pendingF10 = 0; if (!dock.setFreq(f)) log("tune: no answer") else log("tune: ${f / 100000.0} MHz"); continue }
                val m = pendingMode
                if (m >= 0) { pendingMode = -1; dock.setMode(m); continue }
                if (pollWanted) {
                    val s = dock.status(pollN++ % 4 == 0)
                    val st = if (s.vfoB == null && lastVfo != null) Dock.Status(s.f10, s.mode, s.ui, s.tx, s.s, s.sqOpen, lastVfo) else s
                    val old = status
                    if (old == null || old.f10 != st.f10 || old.mode != st.mode || old.vfoB != st.vfoB || old.ui != st.ui || old.tx != st.tx)
                        log("status: ${st.f10 / 100000.0} MHz ${Dock.modeName(st.mode)} VFO ${if (st.vfoB == true) "B" else "A"} S${st.s}${if (st.tx) " TX" else ""}${if (st.ui != 0) " (screen ${st.ui})" else ""}")
                    lastVfo = st.vfoB; status = st; fails = 0
                    ui.post { onStatus?.invoke(st) }
                    SystemClock.sleep(250)
                }
            } catch (e: Exception) {
                if (++fails == 3) { log("status: ${e.message}"); ui.post { onPollFail?.invoke() } }
                SystemClock.sleep(300)
            }
        }
    }
}
