// SPDX-License-Identifier: GPL-3.0-or-later
package dev.shanxal.proxima.radio

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.wifi.p2p.WifiP2pDevice
import android.net.wifi.p2p.WifiP2pManager
import android.os.Looper
import android.os.SystemClock
import androidx.core.content.ContextCompat
import dev.shanxal.proxima.core.DevicePatch
import dev.shanxal.proxima.core.Source
import dev.shanxal.proxima.core.SourceStatus
import dev.shanxal.proxima.core.Observation
import dev.shanxal.proxima.core.Radio
import dev.shanxal.proxima.core.Role
import dev.shanxal.proxima.core.Vendors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Wi-Fi Direct peer discovery: TVs, casting sticks, printers and some cameras offering a direct link.
 * Android reports names and device types only, no signal strength, so these devices get no distance.
 */
@SuppressLint("MissingPermission")
class WifiDirectScanner(
    private val context: Context,
    private val vendors: Vendors,
    private val emit: (Observation) -> Unit,
) : Source("Wi-Fi Direct") {

    private val manager: WifiP2pManager? = context.getSystemService(WifiP2pManager::class.java)
    private var channel: WifiP2pManager.Channel? = null
    private var receiver: BroadcastReceiver? = null
    private var scope: CoroutineScope? = null

    override fun start() {
        if (scope != null) return
        val m = manager ?: run { _status.value = SourceStatus(SourceStatus.State.UNAVAILABLE, "Not supported on this phone"); return }
        val ch = m.initialize(context, Looper.getMainLooper(), null) ?: run {
            _status.value = SourceStatus(SourceStatus.State.UNAVAILABLE, "Wi-Fi Direct isn't available"); return
        }
        channel = ch
        val r = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                if (i.action == WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION) {
                    runCatching { m.requestPeers(ch) { list -> list?.deviceList?.forEach(::publish) } }
                }
            }
        }
        receiver = r
        ContextCompat.registerReceiver(
            context, r, IntentFilter(WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION), ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        val s = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        scope = s
        s.launch {
            while (isActive) {
                runCatching {
                    m.discoverPeers(ch, object : WifiP2pManager.ActionListener {
                        override fun onSuccess() { _status.value = SourceStatus(SourceStatus.State.RUNNING, "Looking for direct-link devices") }
                        override fun onFailure(reason: Int) {
                            _status.value = SourceStatus(
                                SourceStatus.State.LIMITED,
                                if (reason == WifiP2pManager.BUSY) "Wi-Fi is busy; retrying" else "Discovery unavailable (Wi-Fi off?)",
                            )
                        }
                    })
                }
                delay(20_000)
            }
        }
    }

    override fun stop() {
        scope?.cancel(); scope = null
        channel?.let { ch -> runCatching { manager?.stopPeerDiscovery(ch, null) }; runCatching { ch.close() } }
        channel = null
        receiver?.let { runCatching { context.unregisterReceiver(it) } }
        receiver = null
        _status.value = SourceStatus.Off
    }

    private fun publish(d: WifiP2pDevice) {
        val type = categoryOf(d.primaryDeviceType)
        val tags = if (type == "Camera") setOf("p2p-camera") else emptySet()
        emit(
            Observation(
                key = "p2p:${d.deviceAddress.lowercase()}", radio = Radio.WIFI_DIRECT, role = Role.PEER,
                timeMs = SystemClock.elapsedRealtime(),
                patch = DevicePatch(
                    name = d.deviceName, address = d.deviceAddress, vendor = vendors.forMac(d.deviceAddress),
                    model = type, tags = tags,
                ),
            ),
        )
    }

    companion object {
        /** WSC primary device type "category-OUI-subcategory", e.g. "7-0050F204-1". */
        fun categoryOf(primary: String?): String? = when (primary?.substringBefore('-')?.toIntOrNull()) {
            1 -> "Computer"; 2 -> "Input device"; 3 -> "Printer/scanner"; 4 -> "Camera"; 5 -> "Storage"
            6 -> "Network device"; 7 -> "Display/TV"; 8 -> "Multimedia"; 9 -> "Game console"
            10 -> "Phone"; 11 -> "Audio"; 12 -> "Docking"
            else -> null
        }
    }
}
