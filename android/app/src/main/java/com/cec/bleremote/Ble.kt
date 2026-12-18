package com.cec.bleremote

/* Ble.kt - the radio's Bluetooth LE module ("walkie-talkie", service FFE0, data characteristic FFE1 notify + write) as a byte pipe.
   Measured on the real radio (2026-12-17): the module talks UART 9600 to the Dock, the MTU stays 23 (20-byte packets), and it
   passes at most ~450 B/s to the phone (above ~600 B/s it stalls for seconds). Writes are paced to the module's UART speed
   (11 bit times a byte), one 20-byte packet outstanding at a time. FF31 is the module's own settings: never written. */

import android.annotation.SuppressLint
import android.bluetooth.*
import android.content.Context
import android.os.Build
import android.os.SystemClock
import java.util.UUID
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

@SuppressLint("MissingPermission")
class Ble(private val ctx: Context, private val log: (String) -> Unit) {
    companion object {
        val SVC: UUID = UUID.fromString("0000ffe0-0000-1000-8000-00805f9b34fb")
        val DATA: UUID = UUID.fromString("0000ffe1-0000-1000-8000-00805f9b34fb")
        val CCCD: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
        const val UART_BAUD = 9600
    }

    enum class State { IDLE, CONNECTING, READY, LOST }
    @Volatile var state = State.IDLE; private set
    var onState: ((State, String) -> Unit)? = null
    @Volatile var rxBytes = 0L; private set
    @Volatile var txBytes = 0L; private set
    var deviceName = ""; private set
    var deviceAddr = ""; private set

    private var gatt: BluetoothGatt? = null
    private var chr: BluetoothGattCharacteristic? = null
    private var noResp = false

    /* radio -> phone: a ring the reader waits on */
    private val lock = ReentrantLock(); private val cond = lock.newCondition()
    private val ring = ByteArray(16384); private var rh = 0; private var rt = 0

    /* phone -> radio: 20-byte packets, written by one thread, paced */
    private val outQ = LinkedBlockingQueue<ByteArray>()
    private val wrDone = Object(); @Volatile private var wrPending = false
    private var writer: Thread? = null
    @Volatile private var running = false

    private var tries = 0; private var target: BluetoothDevice? = null
    fun connect(d: BluetoothDevice) { tries = 0; open(d) }
    private fun open(d: BluetoothDevice) {
        if (tries == 0) close()
        target = d
        state = State.CONNECTING; deviceName = d.name ?: d.address; deviceAddr = d.address
        onState?.invoke(state, deviceName)
        log("BLE: connecting to $deviceName ($deviceAddr)")
        gatt = if (Build.VERSION.SDK_INT >= 26) d.connectGatt(ctx, false, cb, BluetoothDevice.TRANSPORT_LE) else d.connectGatt(ctx, false, cb)
    }

    fun close() {
        running = false
        writer?.interrupt(); writer = null
        outQ.clear()
        val g = gatt; gatt = null; chr = null
        try { g?.disconnect() } catch (_: Exception) {}
        try { g?.close() } catch (_: Exception) {}
        if (state != State.IDLE) { state = State.IDLE; onState?.invoke(state, "") }
    }

    private val cb = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, st: Int) {
            log("BLE: link state $st (status $status)")
            if (st == BluetoothProfile.STATE_CONNECTED) {
                g.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_HIGH)
                g.discoverServices()
            } else if (st == BluetoothProfile.STATE_DISCONNECTED) {
                running = false
                if (gatt == g && state == State.CONNECTING && tries < 4) {        /* 133 and the like on the first try: again (common on Android) */
                    tries++; try { g.close() } catch (_: Exception) {}; gatt = null
                    val d = target ?: return
                    android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ if (state == State.CONNECTING) open(d) }, 600L * tries)
                    return
                }
                if (gatt == g) { state = State.LOST; onState?.invoke(state, "status $status") }
                try { g.close() } catch (_: Exception) {}
                if (gatt == g) gatt = null
            }
        }
        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            val c = g.getService(SVC)?.getCharacteristic(DATA)
            if (c == null) { log("BLE: no FFE0 / FFE1 on this device"); state = State.LOST; onState?.invoke(state, "no UART service"); g.disconnect(); return }
            chr = c
            noResp = (c.properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0
            g.setCharacteristicNotification(c, true)
            val d = c.getDescriptor(CCCD)
            if (d == null) { ready(); return }
            if (Build.VERSION.SDK_INT >= 33) g.writeDescriptor(d, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
            else @Suppress("DEPRECATION") run { d.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE; g.writeDescriptor(d) }
        }
        override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) { ready() }
        override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) {
            synchronized(wrDone) { wrPending = false; wrDone.notifyAll() }
        }
        @Deprecated("API < 33")
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) {
            @Suppress("DEPRECATION") if (Build.VERSION.SDK_INT < 33) c.value?.let { put(it) }
        }
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) { put(value) }
    }

    private fun ready() {
        flushIn(); outQ.clear()
        running = true
        writer = Thread({ writeLoop() }, "ble-writer").also { it.start() }
        state = State.READY
        log("BLE: ready ($deviceName, ${if (noResp) "write without response" else "write with response"})")
        onState?.invoke(state, deviceName)
    }

    private fun put(d: ByteArray) {
        lock.withLock {
            for (b in d) { val n = (rh + 1) % ring.size; if (n == rt) break; ring[rh] = b; rh = n }
            rxBytes += d.size
            cond.signalAll()
        }
    }

    fun flushIn() = lock.withLock { rt = rh }
    fun available(): Int = lock.withLock { (rh - rt + ring.size) % ring.size }

    /** Is this text among the unread bytes? Does not consume anything (used to spot HamClock's "$HQ,HELLO" without talking to the radio). */
    fun peekHas(s: String): Boolean = lock.withLock {
        val b = s.toByteArray(Charsets.ISO_8859_1)
        val n = (rh - rt + ring.size) % ring.size
        var found = false
        var i = 0
        while (!found && i + b.size <= n) {
            var k = 0
            while (k < b.size && ring[(rt + i + k) % ring.size] == b[k]) k++
            if (k == b.size) found = true
            i++
        }
        found
    }

    /** Wait for n bytes (or the timeout); returns what arrived. */
    fun read(n: Int, timeoutMs: Long): ByteArray {
        val out = ByteArray(n); var got = 0
        val end = SystemClock.uptimeMillis() + timeoutMs
        lock.withLock {
            while (got < n) {
                while (got < n && rt != rh) { out[got++] = ring[rt]; rt = (rt + 1) % ring.size }
                if (got >= n) break
                val left = end - SystemClock.uptimeMillis()
                if (left <= 0 || state != State.READY) break
                cond.await(left, TimeUnit.MILLISECONDS)
            }
        }
        return if (got == n) out else out.copyOf(got)
    }

    /** One byte or -1 within the timeout. */
    fun read1(timeoutMs: Long): Int { val b = read(1, timeoutMs); return if (b.isEmpty()) -1 else b[0].toInt() and 0xFF }

    fun write(b: ByteArray) {
        var i = 0
        while (i < b.size) { outQ.put(b.copyOfRange(i, minOf(b.size, i + 20))); i += 20 }
    }

    /** Block until every queued byte has gone out (with the pacing). */
    fun drain(timeoutMs: Long = 5000) {
        val end = SystemClock.uptimeMillis() + timeoutMs
        while ((outQ.isNotEmpty() || wrPending) && SystemClock.uptimeMillis() < end && running) Thread.sleep(3)
    }

    @Suppress("DEPRECATION")
    private fun writeLoop() {
        val usPerByte = 11_000_000L / UART_BAUD
        try {
            while (running) {
                val p = outQ.poll(200, TimeUnit.MILLISECONDS) ?: continue
                val g = gatt ?: break; val c = chr ?: break
                val t0 = SystemClock.elapsedRealtimeNanos()
                synchronized(wrDone) { wrPending = true }
                var ok = false
                for (tries in 0 until 50) {
                    ok = if (Build.VERSION.SDK_INT >= 33)
                        g.writeCharacteristic(c, p, if (noResp) BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE else BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT) == BluetoothStatusCodes.SUCCESS
                    else { c.writeType = if (noResp) BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE else BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT; c.value = p; g.writeCharacteristic(c) }
                    if (ok) break
                    Thread.sleep(10)
                }
                if (!ok) { synchronized(wrDone) { wrPending = false }; log("BLE: a write was refused by the phone's stack"); continue }
                synchronized(wrDone) { val end = SystemClock.uptimeMillis() + 1000; while (wrPending && SystemClock.uptimeMillis() < end) wrDone.wait(50) }
                wrPending = false
                txBytes += p.size
                val need = usPerByte * p.size * 1000L - (SystemClock.elapsedRealtimeNanos() - t0)   /* ns */
                if (need > 0) Thread.sleep(need / 1_000_000, (need % 1_000_000).toInt())
            }
        } catch (_: InterruptedException) {}
    }
}
