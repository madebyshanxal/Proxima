// SPDX-License-Identifier: GPL-3.0-or-later
package dev.shanxal.proxima.monitor

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbManager
import android.net.LocalServerSocket
import android.net.LocalSocket
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import dev.shanxal.proxima.core.DevicePatch
import dev.shanxal.proxima.core.Observation
import dev.shanxal.proxima.core.Radio
import dev.shanxal.proxima.core.Receiver
import dev.shanxal.proxima.core.Role
import dev.shanxal.proxima.core.Source
import dev.shanxal.proxima.core.SourceStatus
import dev.shanxal.proxima.core.Vendors
import dev.shanxal.proxima.core.WifiBands
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.DataInputStream
import java.io.EOFException
import java.io.File
import java.io.FileDescriptor
import java.io.OutputStream

/**
 * Monitor mode through a USB Wi-Fi adapter (RTL8812BU / RTL8822BU, e.g. TP-Link Archer T3U Plus).
 *
 * The adapter is opened with Android's USB host API (no root). Its file descriptor is handed to the
 * capture helper — a separate GPL-2.0 program bundled in the APK as libproxima_capture.so — over a local
 * socket; the helper drives the chip with the devourer userspace driver and streams received frames back.
 * Proxima never transmits through the adapter: the helper has no transmit path wired and is never asked to.
 */
class MonitorSource(
    private val context: Context,
    private val vendors: Vendors,
    private val emit: (Observation) -> Unit,
) : Source("USB Wi-Fi adapter") {

    data class AdapterInfo(val name: String, val vidPid: String, val permitted: Boolean)
    data class Stats(
        val channel: Int = 0,
        val framesPerSec: Int = 0,
        val totalFrames: Long = 0,
        val dropped: Long = 0,
        val locked: Boolean = false,
        val capturing: Boolean = false,
        val captureBytes: Long = 0,
    )

    private val usb = context.getSystemService(UsbManager::class.java)
    private val _adapter = MutableStateFlow<AdapterInfo?>(null)
    val adapter: StateFlow<AdapterInfo?> = _adapter.asStateFlow()
    private val _stats = MutableStateFlow(Stats())
    val stats: StateFlow<Stats> = _stats.asStateFlow()

    private var scope: CoroutineScope? = null
    private var process: Process? = null
    private var connection: UsbDeviceConnection? = null
    private var socket: LocalSocket? = null
    private val writeLock = Any()
    @Volatile private var currentChannel = 0
    @Volatile private var lockedChannel: Int? = null
    @Volatile private var pcap: PcapWriter? = null
    private val knownKeys = HashSet<String>()
    private val channelFrames = HashMap<Int, Int>()
    private val agg = Aggregator()
    @Volatile private var wantRunning = false

    private val permissionAction = context.packageName + ".USB_PERMISSION"
    private val usbReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            when (i.action) {
                UsbManager.ACTION_USB_DEVICE_DETACHED -> {
                    if (findAdapter() == null && process != null) { stopCapture(); shutdown("The adapter was unplugged") }
                    refreshAdapter()
                }
                UsbManager.ACTION_USB_DEVICE_ATTACHED -> { refreshAdapter(); if (wantRunning) start() }
                permissionAction -> { refreshAdapter(); if (wantRunning && i.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)) start() }
            }
        }
    }

    init {
        val f = IntentFilter().apply {
            addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
            addAction(permissionAction)
        }
        ContextCompat.registerReceiver(context, usbReceiver, f, ContextCompat.RECEIVER_EXPORTED)
        refreshAdapter()
    }

    fun findAdapter(): UsbDevice? = usb?.deviceList?.values?.firstOrNull { isSupported(it.vendorId, it.productId) }

    fun refreshAdapter() {
        val d = findAdapter()
        _adapter.value = d?.let {
            AdapterInfo(
                name = listOfNotNull(it.manufacturerName, it.productName).joinToString(" ").ifBlank { "USB Wi-Fi adapter" },
                vidPid = "%04x:%04x".format(it.vendorId, it.productId),
                permitted = usb?.hasPermission(it) == true,
            )
        }
        if (d == null && process == null) {
            _status.value = SourceStatus(SourceStatus.State.UNAVAILABLE, "No adapter plugged in")
        }
    }

    fun requestPermission() {
        val d = findAdapter() ?: return
        val pi = PendingIntent.getBroadcast(
            context, 0, Intent(permissionAction).setPackage(context.packageName), PendingIntent.FLAG_MUTABLE,
        )
        usb?.requestPermission(d, pi)
    }

    override fun start() {
        log("start: adapter=${findAdapter()?.let { "%04x:%04x".format(it.vendorId, it.productId) }}")
        wantRunning = true
        if (process != null) return
        val dev = findAdapter() ?: run { refreshAdapter(); return }
        val manager = usb ?: return
        if (!manager.hasPermission(dev)) {
            _status.value = status(SourceStatus.State.NEEDS_PERMISSION, "Allow Proxima to use the adapter")
            requestPermission(); return
        }
        val conn = manager.openDevice(dev) ?: run {
            _status.value = status(SourceStatus.State.ERROR, "Couldn't open the adapter"); return
        }
        connection = conn
        _status.value = status(SourceStatus.State.STARTING, "Starting the capture helper…")
        val s = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        scope = s
        s.launch { runHelper(conn) }
    }

    override fun stop() {
        wantRunning = false
        shutdown(null)
    }

    private fun status(state: SourceStatus.State, detail: String) = SourceStatus(state, detail).also { log("status $state: $detail") }

    private val sessionLog = File(context.cacheDir, "monitor.log")

    /** Logcat rotates within minutes on many phones, so key events also go to cache/monitor.log (kept small). */
    @Synchronized
    private fun log(line: String) {
        Log.i(TAG, line)
        runCatching {
            if (sessionLog.length() > 256 * 1024) sessionLog.writeText(sessionLog.readLines().takeLast(400).joinToString("\n", postfix = "\n"))
            sessionLog.appendText(java.text.SimpleDateFormat("HH:mm:ss.SSS", java.util.Locale.US).format(java.util.Date()) + "  " + line + "\n")
        }
    }

    /** Homing: stay on one channel; null resumes hopping. */
    fun lockChannel(channel: Int?) {
        lockedChannel = channel
        _stats.value = _stats.value.copy(locked = channel != null)
        channel?.let { setChannel(it) }
    }

    /** Starts writing every received frame to [out] as .pcap. */
    fun startCapture(out: OutputStream) {
        stopCapture()
        pcap = PcapWriter(out)
        _stats.value = _stats.value.copy(capturing = true, captureBytes = 0)
    }

    fun stopCapture() {
        pcap?.close()
        pcap = null
        _stats.value = _stats.value.copy(capturing = false)
    }

    private fun shutdown(reason: String?) {
        scope?.cancel(); scope = null
        runCatching { synchronized(writeLock) { socket?.outputStream?.write(byteArrayOf(3, 0, 0, 0)) } }
        runCatching { socket?.close() }; socket = null
        process?.let { p -> runCatching { if (!p.waitFor(1500, java.util.concurrent.TimeUnit.MILLISECONDS)) p.destroy() } }
        process = null
        runCatching { connection?.close() }; connection = null
        refreshAdapter()
        _status.value = if (reason != null) status(SourceStatus.State.ERROR, reason)
        else if (_adapter.value == null) status(SourceStatus.State.UNAVAILABLE, "No adapter plugged in")
        else SourceStatus.Off
    }

    private suspend fun CoroutineScope.runHelper(conn: UsbDeviceConnection) {
        val exe = File(context.applicationInfo.nativeLibraryDir, "libproxima_capture.so")
        if (!exe.canExecute()) {
            _status.value = status(SourceStatus.State.ERROR, "The capture helper is missing from this build")
            return
        }
        val name = "proxima-capture-" + SystemClock.elapsedRealtimeNanos()
        val server = LocalServerSocket(name)
        val log = File(context.cacheDir, "capture-helper.log")
        val startChannel = lockedChannel ?: 6
        val proc = runCatching {
            ProcessBuilder(exe.absolutePath, "--socket", name, "--lockdir", context.cacheDir.absolutePath, "--channel", "$startChannel")
                .redirectErrorStream(true)
                .redirectOutput(log)
                .start()
        }.getOrElse {
            server.close()
            _status.value = status(SourceStatus.State.ERROR, "Couldn't start the capture helper: ${it.message}")
            return
        }
        process = proc
        log("helper started; waiting for it to connect")
        // accept() has no timeout: close the server if the helper doesn't connect in time
        val watchdog = launch { delay(5_000); runCatching { server.close() } }
        val sock = runCatching { server.accept() }.getOrNull()
        watchdog.cancel()
        runCatching { server.close() }
        if (sock == null) {
            shutdown("The capture helper didn't start (see the log in Sources)")
            return
        }
        socket = sock
        log("helper connected; handing over the adapter")
        // hand over the adapter: one byte with the USB descriptor attached
        val pfd = ParcelFileDescriptor.fromFd(conn.fileDescriptor)
        runCatching {
            synchronized(writeLock) {
                sock.setFileDescriptorsForSend(arrayOf<FileDescriptor>(pfd.fileDescriptor))
                sock.outputStream.write(1)
                sock.outputStream.flush()
                sock.setFileDescriptorsForSend(null)
            }
        }
        pfd.close()
        currentChannel = startChannel
        val hopper = launch { hopLoop() }
        val flusher = launch { while (isActive) { delay(200); agg.flush(emit) } }
        val counter = launch { statsLoop() }
        try {
            readLoop(DataInputStream(sock.inputStream.buffered(256 * 1024)))
        } finally {
            hopper.cancel(); flusher.cancel(); counter.cancel()
        }
        log("read loop ended after $frameCount frames; helper exit=${runCatching { proc.exitValue() }.getOrNull()}")
        if (wantRunning && scope != null) shutdown(lastError ?: "The capture helper stopped")
    }

    @Volatile private var lastError: String? = null
    @Volatile private var frameCount = 0L
    @Volatile private var dropped = 0L

    private fun readLoop(input: DataInputStream) {
        val hdr = ByteArray(8)
        var buf = ByteArray(4096)
        while (true) {
            try { input.readFully(hdr) } catch (e: EOFException) { return } catch (e: Exception) { return }
            if (hdr[0] != 'P'.code.toByte() || hdr[1] != 'X'.code.toByte()) { lastError = "Bad data from the capture helper"; return }
            val type = hdr[2].toInt()
            val len = (hdr[4].toInt() and 0xff) or ((hdr[5].toInt() and 0xff) shl 8) or
                ((hdr[6].toInt() and 0xff) shl 16) or ((hdr[7].toInt() and 0xff) shl 24)
            if (len < 0 || len > 1 shl 20) { lastError = "Bad record length"; return }
            if (buf.size < len) buf = ByteArray(len)
            input.readFully(buf, 0, len)
            when (type) {
                1 -> onFrame(buf, len)
                2 -> onStatus(String(buf, 0, len, Charsets.UTF_8))
                3 -> { lastError = String(buf, 0, len, Charsets.UTF_8); log("helper error: $lastError"); return }
            }
        }
    }

    private fun onStatus(text: String) {
        if (!text.startsWith("stats") || frameCount % 50L == 0L) log("helper: $text")
        when {
            text.startsWith("ready") -> _status.value = status(SourceStatus.State.RUNNING, "Monitor mode on (receive only)")
            text.startsWith("stats") -> dropped = Regex("dropped=(\\d+)").find(text)?.groupValues?.get(1)?.toLongOrNull() ?: dropped
        }
    }

    private fun onFrame(b: ByteArray, len: Int) {
        if (len < 12) return
        val rssiA = b[0].toInt().takeIf { it != 127 }
        val rssiB = b[1].toInt().takeIf { it != 127 }
        val ch = b[2].toInt() and 0xff
        val crcErr = b[3].toInt() and 1 != 0
        val frameLen = len - 12
        frameCount++
        channelFrames.merge(ch, 1, Int::plus)
        val rssi = listOfNotNull(rssiA, rssiB).maxOrNull()
        val freq = WifiBands.freqOf(ch)
        pcap?.let { w ->
            w.write(b.copyOfRange(12, len), frameLen, freq, rssi, System.currentTimeMillis() * 1000)
            if (w.full) stopCapture()
        }
        if (crcErr) return
        val f = FrameParser.parse(b.copyOfRange(12, len)) ?: return
        val now = SystemClock.elapsedRealtime()
        when (f.kind) {
            FrameParser.Kind.BEACON, FrameParser.Kind.PROBE_RESPONSE -> {
                val ap = f.transmitter ?: return
                val hidden = f.kind == FrameParser.Kind.BEACON && f.ssid.isNullOrEmpty()
                agg.add(
                    "wifi:$ap", Role.ACCESS_POINT, now, rssi, freq, 0, 0,
                    DevicePatch(
                        ssid = f.ssid?.takeIf { it.isNotEmpty() },
                        hidden = if (f.kind == FrameParser.Kind.BEACON) hidden else null,
                        address = ap, vendor = vendors.forMac(ap), channel = f.channel ?: ch,
                    ),
                )
                knownKeys += "wifi:$ap"
            }
            FrameParser.Kind.PROBE_REQUEST -> {
                val sta = f.transmitter ?: return
                if (FrameParser.isMulticast(sta)) return
                agg.add(
                    "wifi:$sta", Role.CLIENT, now, rssi, freq, 0, 0,
                    DevicePatch(
                        address = sta, vendor = vendors.forMac(sta),
                        probedSsids = f.ssid?.takeIf { it.isNotEmpty() }?.let { setOf(it) },
                    ),
                )
                knownKeys += "wifi:$sta"
            }
            FrameParser.Kind.ASSOC_REQUEST, FrameParser.Kind.REASSOC_REQUEST -> {
                val sta = f.transmitter ?: return
                val ap = f.receiver ?: return
                agg.add("wifi:$sta", Role.CLIENT, now, rssi, freq, 0, 0, DevicePatch(address = sta, vendor = vendors.forMac(sta), associatedTo = ap))
                // an association request names the network: this reveals hidden SSIDs
                f.ssid?.takeIf { it.isNotEmpty() }?.let { agg.add("wifi:$ap", Role.ACCESS_POINT, now, null, freq, 0, 0, DevicePatch(ssid = it)) }
                knownKeys += "wifi:$sta"
            }
            FrameParser.Kind.DATA -> {
                val ta = f.transmitter ?: return
                when (f.uplink) {
                    true -> {
                        agg.add("wifi:$ta", Role.CLIENT, now, rssi, freq, frameLen.toLong(), 0,
                            DevicePatch(address = ta, vendor = vendors.forMac(ta), associatedTo = f.bssid))
                        knownKeys += "wifi:$ta"
                    }
                    false -> {
                        agg.add("wifi:$ta", Role.ACCESS_POINT, now, rssi, freq, 0, 0, null)
                        val sta = f.receiver
                        if (sta != null && !FrameParser.isMulticast(sta)) {
                            agg.add("wifi:$sta", Role.CLIENT, now, null, freq, 0, frameLen.toLong(),
                                DevicePatch(address = sta, vendor = vendors.forMac(sta), associatedTo = ta))
                            knownKeys += "wifi:$sta"
                        }
                    }
                    null -> if ("wifi:$ta" in knownKeys) agg.add("wifi:$ta", Role.CLIENT, now, rssi, freq, 0, 0, null)
                }
            }
            FrameParser.Kind.CONTROL, FrameParser.Kind.OTHER_MGMT -> {
                val ta = f.transmitter ?: return
                if ("wifi:$ta" in knownKeys) agg.add("wifi:$ta", null, now, rssi, freq, 0, 0, null)
            }
        }
    }

    private fun setChannel(ch: Int) {
        val s = socket ?: return
        val bandChange = (ch <= 14) != (currentChannel <= 14) || currentChannel == 0
        runCatching {
            synchronized(writeLock) { s.outputStream.write(byteArrayOf(if (bandChange) 1 else 2, ch.toByte(), 0, 0)) }
        }
        currentChannel = ch
    }

    private suspend fun CoroutineScope.hopLoop() {
        var i = 0
        while (isActive) {
            val locked = lockedChannel
            if (locked != null) {
                if (currentChannel != locked) setChannel(locked)
                delay(500); continue
            }
            val ch = HOP_CHANNELS[i % HOP_CHANNELS.size]
            i++
            setChannel(ch)
            val busy = channelFrames[ch] ?: 0
            val base = if (ch == 1 || ch == 6 || ch == 11) 220L else if (ch <= 14) 120L else 150L
            delay(base + (busy * 2L).coerceAtMost(300))
            if (i % HOP_CHANNELS.size == 0) channelFrames.clear()
        }
    }

    private suspend fun CoroutineScope.statsLoop() {
        var last = frameCount
        while (isActive) {
            delay(1000)
            val now = frameCount
            _stats.value = _stats.value.copy(
                channel = currentChannel, framesPerSec = (now - last).toInt(), totalFrames = now, dropped = dropped,
                captureBytes = pcap?.written ?: _stats.value.captureBytes,
            )
            last = now
        }
    }

    /** Collapses per-frame readings into one observation per device every 200 ms. */
    private inner class Aggregator {
        private inner class Bucket(var role: Role?) {
            var rssiMax = Int.MIN_VALUE
            var rssiSum = 0L
            var n = 0
            var up = 0L
            var down = 0L
            var freq = 0
            var time = 0L
            var patch: DevicePatch? = null
        }
        private val buckets = HashMap<String, Bucket>()

        @Synchronized
        fun add(key: String, role: Role?, time: Long, rssi: Int?, freq: Int, up: Long, down: Long, patch: DevicePatch?) {
            val b = buckets.getOrPut(key) { Bucket(role) }
            if (b.role == null || role == Role.ACCESS_POINT) b.role = role ?: b.role
            if (rssi != null) { b.rssiSum += rssi; b.n++; b.rssiMax = maxOf(b.rssiMax, rssi) }
            b.up += up; b.down += down; b.freq = freq; b.time = time
            if (patch != null) b.patch = merge(b.patch, patch)
        }

        private fun merge(a: DevicePatch?, b: DevicePatch): DevicePatch = if (a == null) b else a.copy(
            ssid = b.ssid ?: a.ssid, hidden = b.hidden ?: a.hidden, address = b.address ?: a.address,
            vendor = b.vendor ?: a.vendor, channel = b.channel ?: a.channel, associatedTo = b.associatedTo ?: a.associatedTo,
            probedSsids = (a.probedSsids.orEmpty() + b.probedSsids.orEmpty()).ifEmpty { null },
        )

        fun flush(sink: (Observation) -> Unit) {
            val out: List<Pair<String, Bucket>>
            synchronized(this) { out = buckets.toList(); buckets.clear() }
            for ((key, b) in out) {
                sink(
                    Observation(
                        key = key, radio = Radio.WIFI, role = b.role ?: Role.CLIENT, timeMs = b.time,
                        // mean of the frames in this window, a little towards the peak (the strongest path)
                        rssi = if (b.n > 0) ((b.rssiSum.toDouble() / b.n) * 0.6 + b.rssiMax * 0.4).toInt() else null,
                        receiver = Receiver.DONGLE, freqMhz = b.freq, bytesUp = b.up, bytesDown = b.down, patch = b.patch,
                    ),
                )
            }
        }
    }

    companion object {
        private const val TAG = "ProximaMonitor"
        val HOP_CHANNELS = listOf(1, 6, 11, 36, 40, 44, 48, 2, 7, 12, 149, 153, 157, 161, 165, 3, 8, 13, 52, 56, 60, 64,
            4, 9, 100, 104, 108, 112, 116, 120, 124, 128, 5, 10, 132, 136, 140, 144)

        /** Known RTL8812BU / RTL8822BU adapters; any Realtek-vendor adapter is also offered (the helper checks the chip). */
        private val KNOWN = setOf(
            0x0bda to 0xb812, 0x0bda to 0xb82c, 0x0bda to 0x2102,
            0x2357 to 0x012d, 0x2357 to 0x012e, 0x2357 to 0x0138, 0x2357 to 0x0115,
            0x0b05 to 0x184c, 0x0b05 to 0x1870, 0x0b05 to 0x1874, 0x0b05 to 0x1841,
            0x7392 to 0xb822, 0x13b1 to 0x0043, 0x0846 to 0x9055, 0x2001 to 0x331e, 0x2001 to 0x331c,
            0x20f4 to 0x808a, 0x056e to 0x4011, 0x0e66 to 0x0025, 0x04ca to 0x8602, 0x0411 to 0x0312,
        )

        fun isSupported(vid: Int, pid: Int) = (vid to pid) in KNOWN || vid == 0x0bda
    }
}
