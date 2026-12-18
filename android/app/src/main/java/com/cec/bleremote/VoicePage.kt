package com.cec.bleremote

/* VoicePage.kt - the voice lab: the receiver's audio on the phone with the radio app CEC BT Voice (CECDockerApp/apps/btvoice:
   Codec2 2400 / 1600, frames A7 5C type len payload sum, paced by the radio to < 400 B/s - the BLE module's limit).
   Start: the app is started over CAT, then the pipe carries its frames (the link worker stays quiet). Stop: BYE ends the app on
   the radio (btvoice 0.2) and the port is CAT again. Player: 0.5 s collected first, re-buffered only on a real AudioTrack underrun. */

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.SystemClock
import android.view.View
import android.widget.TextView
import java.util.Locale
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit

class VoicePage(private val a: MainActivity) : Page {
    private val u = a.u
    override val view: View
    private val tvState: TextView; private val tvRx: TextView; private val tvStats: TextView
    private val meter = SMeter(a)
    @Volatile private var on = false
    private var reader: Thread? = null

    init {
        val root = u.col(14)
        root.addView(u.title("Voice lab"))
        root.addView(u.card().apply {
            addView(u.text(("The receiver's audio on the phone, for tests and special cases. The radio runs the CEC BT Voice app (Codec2) while this is on; " +
                "the other pages wait until you stop it."), 13f, C.SUB))
        }, u.lp(bottom = 12))
        tvState = u.text("Off", 15f, C.TEXT, true)
        val disp = u.card()
        disp.addView(tvState)
        tvRx = u.mono("", 26f, C.TEXT).apply { setPadding(0, u.dp(8), 0, u.dp(4)) }
        disp.addView(tvRx)
        disp.addView(meter, u.lp(h = u.dp(30), top = 6))
        tvStats = u.text("", 12f, C.SUB).apply { setPadding(0, u.dp(8), 0, 0) }
        disp.addView(tvStats)
        root.addView(disp, u.lp(bottom = 12))
        val r0 = u.row()
        r0.addView(u.button("Start", Ui.B.PRIMARY) { start() }, u.wlp(1f, 0))
        r0.addView(u.button("Stop", Ui.B.DANGER) { stop() }, u.wlp(1f).apply { leftMargin = u.dp(8) })
        root.addView(r0, u.lp(bottom = 10))
        val r1 = u.row()
        for ((n, v) in listOf("SQL" to 1, "ALL" to 2, "TONE" to 3, "OFF" to 0))
            r1.addView(u.button(n, Ui.B.SOFT) { if (on) send(0x14, byteArrayOf(v.toByte())) }, u.wlp(1f, 3))
        root.addView(r1)
        root.addView(u.text("SQL: audio while the squelch is open · ALL: always (monitor) · TONE: a test tone from the radio. Delay about 1 s.", 12f, C.DIM).apply { setPadding(u.dp(4), u.dp(12), u.dp(4), 0) })
        view = u.scroll(root)
    }

    /* ---------------- start / stop ---------------- */
    private fun start() {
        if (on) return
        if (!a.link.online) { a.toast("Connect to the radio first"); return }
        val apps = AppsPageRef.page ?: return
        tvState.text = "Starting CEC BT Voice on the radio…"
        apps.runByName("CEC BT Voice") { ok ->
            if (!ok) { tvState.text = "CEC BT Voice is not installed on the radio (Apps > App Store or a .cpk file)"; return@runByName }
            a.link.voiceOwnsPipe = true
            on = true
            a.ui.postDelayed({ begin() }, 1500)
        }
    }
    fun stop() {
        if (!on) return
        on = false
        send(0x14, byteArrayOf(0)); send(0x02, ByteArray(0))
        reader?.join(800); reader = null
        stopPlayer()
        tvState.text = "Off"
        a.ui.postDelayed({ a.link.voiceOwnsPipe = false; a.ble.flushIn(); if (a.ble.state == Ble.State.READY) a.link.hello() }, 1500)
    }
    fun linkLost() { if (on) { on = false; stopPlayer(); a.link.voiceOwnsPipe = false; tvState.text = "The link was lost" } }
    override fun onHide() {}

    private fun send(t: Int, p: ByteArray) {
        val f = ByteArray(5 + p.size); f[0] = 0xA7.toByte(); f[1] = 0x5C; f[2] = t.toByte(); f[3] = p.size.toByte()
        p.copyInto(f, 4); var s = t + p.size; for (x in p) s += x.toInt() and 0xFF; f[4 + p.size] = s.toByte()
        a.ble.write(f)
    }

    /* ---------------- the frames ---------------- */
    private var c2 = 0L; private var c2Bytes = 6; private var mode = 0
    private var pkts = 0; private var lost = 0; private var lastSeq = -1; private var bytes = 0L; private var t0 = 0L; private var lastRx = 0L
    private fun begin() {
        a.ble.flushIn()
        pkts = 0; lost = 0; lastSeq = -1; bytes = 0; t0 = SystemClock.uptimeMillis(); lastRx = t0
        send(0x01, byteArrayOf(2))
        startPlayer()
        reader = Thread({ readLoop() }, "voice").also { it.start() }
        tvState.text = "Waiting for the radio…"
    }
    private fun readLoop() {
        val buf = ByteArray(512); var n = 0; var lastPing = 0L; var lastHello = SystemClock.uptimeMillis(); var gotInfo = false
        while (on) {
            val b = a.ble.read(1, 100)
            val now = SystemClock.uptimeMillis()
            if (now - lastPing > 1000) { lastPing = now; send(0x03, ByteArray(0)); a.ui.post { stats() } }
            if (!gotInfo && now - lastHello > 2000) { lastHello = now; send(0x01, byteArrayOf(2)) }
            if (b.isEmpty()) continue
            if (n == buf.size) n = 0
            buf[n++] = b[0]; bytes++; lastRx = now
            /* frames: A7 5C type len payload sum */
            var i = 0
            while (true) {
                while (i + 1 < n && !(buf[i] == 0xA7.toByte() && buf[i + 1] == 0x5C.toByte())) i++
                if (i + 4 > n) break
                val t = buf[i + 2].toInt() and 0xFF; val len = buf[i + 3].toInt() and 0xFF
                if (len > 72) { i += 2; continue }
                if (i + 5 + len > n) break
                var s = t + len; for (k in 0 until len) s += buf[i + 4 + k].toInt() and 0xFF
                if ((s and 0xFF) == (buf[i + 4 + len].toInt() and 0xFF)) { if (t == 0x81) gotInfo = true; handle(t, buf.copyOfRange(i + 4, i + 4 + len)); i += 5 + len } else i += 2
            }
            if (i > 0) { System.arraycopy(buf, i, buf, 0, n - i); n -= i }
        }
    }
    private fun handle(t: Int, p: ByteArray) {
        when (t) {
            0x81 -> if (p.size >= 7 && p[1].toInt() == 2) {
                val m = Dock.u16(p, 2)
                synchronized(this) { if (c2 != 0L) Codec2.destroy(c2); c2 = Codec2.create(m); c2Bytes = p[5].toInt(); mode = m }
                val id = String(p.copyOfRange(7, p.size))
                a.log("voice: $id, Codec2 $m, ${p[6]} frames a packet")
                a.ui.post { tvState.text = id }
            }
            0x90 -> if (p.size >= 12) {
                val f10 = Dock.u32(p, 0); val sm = p[10].toInt() and 0xFF; val fl = p[11].toInt() and 0xFF; val bat = p[12].toInt() and 0xFF
                a.ui.post {
                    tvRx.text = String.format(Locale.US, "%.5f MHz", f10 / 100000.0)
                    meter.tx = fl and 2 != 0; meter.s = sm
                    sqText = (if (fl and 1 != 0) "squelch open" else "squelch closed") + (if (fl and 32 != 0) " · streaming" else "") +
                        String.format(Locale.US, " · %.1f V", bat / 10.0)
                }
            }
            0xA0 -> rxAudio(p)
            0x93 -> a.log("radio: " + String(p))
        }
    }
    private var sqText = ""
    private fun stats() {
        if (!on) return
        val secs = maxOf(1L, (SystemClock.uptimeMillis() - t0) / 1000)
        tvStats.text = "$sqText\n" + String.format(Locale.US, "%d B/s · %s %d · %s %d · %s %d ms · %s %d", bytes / secs, "packets", pkts, "lost", lost,
            "buffer", pcmQ.size * 20, "re-buffered", dry)
        if (SystemClock.uptimeMillis() - lastRx > 4000) tvStats.text = "The radio is silent… (is CEC BT Voice running?)"
    }
    private fun rxAudio(p: ByteArray) {
        if (p.isEmpty()) return
        val seq = p[0].toInt() and 0xFF
        if (lastSeq >= 0 && seq != ((lastSeq + 1) and 0xFF)) lost += (seq - lastSeq - 1) and 0xFF
        lastSeq = seq; pkts++
        synchronized(this) {
            if (c2 == 0L) return
            val ns = Codec2.samples(c2); val pcm = ShortArray(ns)
            var o = 1
            while (o + c2Bytes <= p.size) {
                Codec2.decode(c2, p, o, pcm); o += c2Bytes
                var i = 0
                while (i < ns) { val b = pcm.copyOfRange(i, minOf(ns, i + 160)); if (!pcmQ.offer(b)) { pcmQ.poll(); pcmQ.offer(b) }; i += 160 }
            }
        }
    }

    /* ---------------- the player (8000 Hz) ---------------- */
    private val pcmQ = ArrayBlockingQueue<ShortArray>(400)
    @Volatile private var playing = false
    private var player: Thread? = null
    @Volatile private var dry = 0
    private fun startPlayer() {
        if (playing) return
        playing = true; pcmQ.clear(); dry = 0
        player = Thread {
            val min = AudioTrack.getMinBufferSize(8000, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
            val tr = AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(8000).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setBufferSizeInBytes(maxOf(min, 8000)).setTransferMode(AudioTrack.MODE_STREAM).build()
            tr.play()
            while (playing && pcmQ.size * 20 < 500) Thread.sleep(20)          /* 0.5 s before the first sound */
            var lastUnder = tr.underrunCount
            while (playing) {
                val b = pcmQ.poll(100, TimeUnit.MILLISECONDS) ?: continue
                tr.write(b, 0, b.size)
                val un = tr.underrunCount
                if (un != lastUnder) { lastUnder = un; dry++; tr.pause(); while (playing && pcmQ.size * 20 < 400) Thread.sleep(20); tr.play() }
            }
            tr.stop(); tr.release()
        }.also { it.start() }
    }
    private fun stopPlayer() { playing = false; player?.join(500); player = null; pcmQ.clear() }
}

/** The apps page, for the voice lab (it starts CEC BT Voice by name). */
object AppsPageRef { var page: AppsPage? = null }
