// SPDX-License-Identifier: GPL-3.0-or-later
package dev.shanxal.proxima.radio

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.wifi.ScanResult
import android.net.wifi.WifiManager
import android.net.wifi.rtt.RangingRequest
import android.net.wifi.rtt.RangingResult
import android.net.wifi.rtt.RangingResultCallback
import android.net.wifi.rtt.WifiRttManager
import android.os.Build
import android.os.SystemClock
import androidx.core.content.ContextCompat
import dev.shanxal.proxima.core.DevicePatch
import dev.shanxal.proxima.core.Source
import dev.shanxal.proxima.core.SourceStatus
import dev.shanxal.proxima.core.SystemState
import dev.shanxal.proxima.core.Method
import dev.shanxal.proxima.core.Observation
import dev.shanxal.proxima.core.Radio
import dev.shanxal.proxima.core.Role
import dev.shanxal.proxima.core.Vendors
import dev.shanxal.proxima.core.WifiBands
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * The phone's own Wi-Fi scan: every access point on 2.4, 5 and 6 GHz, hidden ones included, with
 * maker and model details from the router's WPS data, plus Wi-Fi RTT ranging to routers that support it.
 *
 * Android limits apps to 4 scans per 2 minutes unless "Wi-Fi scan throttling" is turned off in
 * Developer options (or through Shizuku); the scanner detects which applies and paces itself.
 */
@SuppressLint("MissingPermission")
class WifiScanner(
    private val context: Context,
    private val vendors: Vendors,
    private val emit: (Observation) -> Unit,
) : Source("Wi-Fi") {

    private val wifi = context.getSystemService(WifiManager::class.java)
    private val rtt: WifiRttManager? =
        if (context.packageManager.hasSystemFeature("android.hardware.wifi.rtt")) context.getSystemService(WifiRttManager::class.java) else null
    private var scope: CoroutineScope? = null
    private var receiver: BroadcastReceiver? = null
    private val latest = ConcurrentHashMap<String, ScanResult>()
    private val rttExecutor = Executors.newSingleThreadExecutor()
    @Volatile private var resultsArrived = 0L

    /** True when Android's scan throttling is on (4 scans per 2 minutes). */
    val throttled: Boolean get() = runCatching { wifi.isScanThrottleEnabled }.getOrDefault(true)

    /** True when this phone can do Wi-Fi RTT ranging. */
    val rttSupported: Boolean get() = rtt != null

    override fun start() {
        if (scope != null) return
        if (!wifi.isWifiEnabled && !wifi.isScanAlwaysAvailable) {
            _status.value = SourceStatus(SourceStatus.State.UNAVAILABLE, "Wi-Fi is off")
        }
        val s = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        scope = s
        val r = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                resultsArrived = SystemClock.elapsedRealtime()
                s.launch { publish() }
            }
        }
        receiver = r
        ContextCompat.registerReceiver(
            context, r, IntentFilter(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION), ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        s.launch { publish() }
        s.launch { scanLoop() }
        if (rtt != null) s.launch { rttLoop() }
    }

    override fun stop() {
        scope?.cancel()
        scope = null
        receiver?.let { runCatching { context.unregisterReceiver(it) } }
        receiver = null
        _status.value = SourceStatus.Off
    }

    private suspend fun CoroutineScope.scanLoop() {
        while (isActive) {
            val throttledNow = throttled
            val started = runCatching { wifi.startScan() }.getOrDefault(false)
            _status.value = when {
                !SystemState.locationOn(context) -> SourceStatus(SourceStatus.State.UNAVAILABLE, "Location is off: Android gives no scan results")
                !wifi.isWifiEnabled && !wifi.isScanAlwaysAvailable -> SourceStatus(SourceStatus.State.UNAVAILABLE, "Wi-Fi is off")
                throttledNow -> SourceStatus(SourceStatus.State.LIMITED, "Android's scan limit is on: 4 scans every 2 minutes")
                started -> SourceStatus(SourceStatus.State.RUNNING, "Scanning about every 3 s")
                else -> SourceStatus(SourceStatus.State.LIMITED, "Android refused this scan; retrying")
            }
            // wait for the results (or a timeout), then pace the next scan
            val t0 = SystemClock.elapsedRealtime()
            while (isActive && resultsArrived < t0 && SystemClock.elapsedRealtime() - t0 < 6000) delay(150)
            delay(if (!SystemState.locationOn(context)) 3_000 else if (throttledNow || !started) 30_000 else 1_200)
        }
    }

    private fun publish() {
        val results = runCatching { wifi.scanResults }.getOrNull() ?: return
        val nowBoot = SystemClock.elapsedRealtime()
        for (r in results) {
            val bssid = r.BSSID ?: continue
            latest[bssid] = r
            val ageMs = nowBoot - r.timestamp / 1000
            val ssid = ssidOf(r)
            val wps = parseWps(r)
            val tags = HashSet<String>()
            if (r.is80211mcResponder || (Build.VERSION.SDK_INT >= 35 && r.is80211azNtbResponder)) tags += "rtt-responder"
            emit(
                Observation(
                    key = "wifi:${bssid.lowercase()}",
                    radio = Radio.WIFI,
                    role = Role.ACCESS_POINT,
                    timeMs = nowBoot - ageMs.coerceAtLeast(0),
                    // results older than 15 s are Android's cache; keep their details but not their signal
                    rssi = r.level.takeIf { ageMs < 15_000 },
                    freqMhz = r.frequency,
                    patch = DevicePatch(
                        ssid = ssid,
                        hidden = ssid.isNullOrEmpty(),
                        address = bssid.lowercase(),
                        vendor = wps["manufacturer"] ?: vendors.forMac(bssid),
                        model = listOfNotNull(wps["model"], wps["modelNumber"]).joinToString(" ").ifBlank { null },
                        name = wps["deviceName"],
                        channel = WifiBands.channelOf(r.frequency),
                        widthMhz = widthOf(r.channelWidth),
                        standard = standardOf(r.wifiStandard),
                        security = securityOf(r.capabilities),
                        rttCapable = "rtt-responder" in tags,
                        group = r.apMldMacAddress?.toString()?.let { "mld:$it" } ?: groupOf(bssid),
                        tags = tags,
                    ),
                ),
            )
        }
    }

    private suspend fun CoroutineScope.rttLoop() {
        val manager = rtt ?: return
        while (isActive) {
            val responders = latest.values.filter {
                (it.is80211mcResponder || (Build.VERSION.SDK_INT >= 35 && it.is80211azNtbResponder)) &&
                    SystemClock.elapsedRealtime() - it.timestamp / 1000 < 60_000
            }
            val focus = focusKey?.removePrefix("wifi:")
            if (responders.isNotEmpty() && manager.isAvailable) {
                val max = runCatching { RangingRequest.getMaxPeers() }.getOrDefault(10)
                val chosen = responders.sortedWith(compareByDescending<ScanResult> { it.BSSID.equals(focus, true) }.thenByDescending { it.level }).take(max)
                val req = runCatching { RangingRequest.Builder().addAccessPoints(chosen).build() }.getOrNull()
                if (req != null) {
                    runCatching {
                        manager.startRanging(req, rttExecutor, object : RangingResultCallback() {
                            override fun onRangingFailure(code: Int) {}
                            override fun onRangingResults(results: MutableList<RangingResult>) {
                                val now = SystemClock.elapsedRealtime()
                                for (res in results) {
                                    if (res.status != RangingResult.STATUS_SUCCESS) continue
                                    val mac = res.macAddress?.toString() ?: continue
                                    emit(
                                        Observation(
                                            key = "wifi:${mac.lowercase()}", radio = Radio.WIFI, role = Role.ACCESS_POINT,
                                            timeMs = now, rssi = res.rssi,
                                            rangeM = res.distanceMm / 1000.0,
                                            rangeStdM = res.distanceStdDevMm / 1000.0,
                                            rangeMethod = Method.RTT,
                                        ),
                                    )
                                }
                            }
                        })
                    }
                }
            }
            delay(if (focus != null && responders.any { it.BSSID.equals(focus, true) }) 250 else 1_000)
        }
    }

    companion object {
        fun ssidOf(r: ScanResult): String? {
            val raw = r.wifiSsid?.bytes?.takeIf { it.isNotEmpty() && it.any { b -> b != 0.toByte() } } ?: return null
            return runCatching { String(raw, Charsets.UTF_8) }.getOrNull()
        }

        fun widthOf(w: Int): Int? = when (w) {
            ScanResult.CHANNEL_WIDTH_20MHZ -> 20
            ScanResult.CHANNEL_WIDTH_40MHZ -> 40
            ScanResult.CHANNEL_WIDTH_80MHZ -> 80
            ScanResult.CHANNEL_WIDTH_160MHZ, ScanResult.CHANNEL_WIDTH_80MHZ_PLUS_MHZ -> 160
            ScanResult.CHANNEL_WIDTH_320MHZ -> 320
            else -> null
        }

        fun standardOf(s: Int): String? = when (s) {
            ScanResult.WIFI_STANDARD_11BE -> "Wi-Fi 7"
            ScanResult.WIFI_STANDARD_11AX -> "Wi-Fi 6/6E"
            ScanResult.WIFI_STANDARD_11AC -> "Wi-Fi 5"
            ScanResult.WIFI_STANDARD_11N -> "Wi-Fi 4"
            ScanResult.WIFI_STANDARD_LEGACY -> "Legacy (a/b/g)"
            else -> null
        }

        fun securityOf(cap: String?): String {
            val c = cap.orEmpty()
            return when {
                "SAE" in c && "PSK" in c -> "WPA2/WPA3"
                "SAE" in c -> "WPA3"
                "EAP" in c -> "Enterprise"
                "PSK" in c -> "WPA2"
                "WEP" in c -> "WEP"
                "OWE" in c -> "Enhanced Open"
                else -> "Open"
            }
        }

        /** Band entries of one router usually differ only in the address's last nibble or its local bit. */
        fun groupOf(bssid: String): String {
            val b = bssid.split(':').mapNotNull { it.toIntOrNull(16) }
            if (b.size != 6) return "bss:$bssid"
            return "grp:%02x%02x%02x%02x%02x%x".format(b[0] and 0xFD, b[1], b[2], b[3], b[4], b[5] shr 4)
        }

        /** WPS attributes (Wi-Fi Simple Configuration vendor element, OUI 00:50:F2 type 4). */
        fun parseWps(r: ScanResult): Map<String, String> {
            val out = HashMap<String, String>()
            val ies = runCatching { r.informationElements }.getOrNull() ?: return out
            for (ie in ies) {
                if (ie.id != 221) continue
                val buf: ByteBuffer = ie.bytes.duplicate()
                if (buf.remaining() < 4) continue
                val o1 = buf.get().toInt() and 0xff; val o2 = buf.get().toInt() and 0xff
                val o3 = buf.get().toInt() and 0xff; val type = buf.get().toInt() and 0xff
                if (o1 != 0x00 || o2 != 0x50 || o3 != 0xF2 || type != 0x04) continue
                while (buf.remaining() >= 4) {
                    val t = buf.short.toInt() and 0xffff
                    val l = buf.short.toInt() and 0xffff
                    if (l > buf.remaining()) break
                    val v = ByteArray(l).also { buf.get(it) }
                    val text = String(v, Charsets.UTF_8).trim { it <= ' ' || it == '\u0000' }
                    if (text.isEmpty() || text.any { it.code < 0x20 }) continue
                    when (t) {
                        0x1011 -> out["deviceName"] = text
                        0x1021 -> out["manufacturer"] = text
                        0x1023 -> out["model"] = text
                        0x1024 -> out["modelNumber"] = text
                    }
                }
            }
            return out
        }
    }
}
