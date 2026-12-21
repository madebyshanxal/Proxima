// SPDX-License-Identifier: GPL-3.0-or-later
package dev.shanxal.proxima.discovery

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.SystemClock
import dev.shanxal.proxima.core.DevicePatch
import dev.shanxal.proxima.core.Observation
import dev.shanxal.proxima.core.Radio
import dev.shanxal.proxima.core.Role
import dev.shanxal.proxima.core.Vendors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.net.DatagramPacket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.MulticastSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * Network check: asks the Wi-Fi network you've joined what's on it, using standard discovery only.
 *  - ONVIF WS-Discovery: IP cameras answer "who's a camera?" (UDP 3702 multicast).
 *  - SSDP/UPnP and mDNS: smart devices announce themselves.
 *  - One RTSP (video stream, port 554/8554) check on each device that answered. No other ports are probed.
 * It tells you a device is on the network, not where it is.
 */
class NetworkCheck(
    private val context: Context,
    private val vendors: Vendors,
    private val emit: (Observation) -> Unit,
) {
    data class Host(
        val ip: String,
        var name: String? = null,
        var model: String? = null,
        var maker: String? = null,
        var mac: String? = null,
        val services: MutableSet<String> = linkedSetOf(),
        val tags: MutableSet<String> = linkedSetOf(),
    )

    data class Progress(
        val running: Boolean = false,
        val step: String = "",
        val network: String? = null,
        val hosts: List<Host> = emptyList(),
        val isolated: Boolean = false,
        val error: String? = null,
    )

    private val _progress = MutableStateFlow(Progress())
    val progress: StateFlow<Progress> = _progress.asStateFlow()

    /** Optional: the network's neighbour table (IP -> MAC), read through Shizuku. */
    var neighbours: (suspend () -> Map<String, String>)? = null

    suspend fun run() = withContext(Dispatchers.IO) {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        val wifiNet = cm.allNetworksCompat().firstOrNull {
            cm.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        }
        if (wifiNet == null) {
            _progress.value = Progress(error = "Connect to the Wi-Fi you want to check first.")
            return@withContext
        }
        val lp: LinkProperties? = cm.getLinkProperties(wifiNet)
        val local = lp?.linkAddresses?.map { it.address }?.firstOrNull { it is Inet4Address }
        val gateway = lp?.routes?.firstOrNull { it.isDefaultRoute }?.gateway?.hostAddress
        val ssid = runCatching {
            (cm.getNetworkCapabilities(wifiNet)?.transportInfo as? android.net.wifi.WifiInfo)?.ssid?.trim('"')
        }.getOrNull()?.takeIf { it.isNotBlank() && it != "<unknown ssid>" }
        val hosts = ConcurrentHashMap<String, Host>()
        fun host(ip: String) = hosts.getOrPut(ip) { Host(ip) }
        fun publish(step: String) {
            _progress.value = Progress(true, step, ssid, hosts.values.sortedBy { ipSortKey(it.ip) })
        }
        publish("Starting…")

        val wifi = context.getSystemService(WifiManager::class.java)
        val lock = wifi.createMulticastLock("proxima-discovery").apply { setReferenceCounted(false); acquire() }
        try {
            coroutineScope {
                val ws = async { wsDiscovery(wifiNet, local) { ip, scopes, xaddr ->
                    val h = host(ip)
                    h.tags += "onvif"; h.services += "ONVIF camera"
                    scopes["name"]?.let { h.name = it }
                    scopes["hardware"]?.let { h.model = it }
                    scopes["mfr"]?.let { h.maker = it }
                    if (xaddr != null) h.services += "ONVIF: $xaddr"
                    publish("Camera discovery (ONVIF)…")
                } }
                val ss = async { ssdp(wifiNet, local) { ip, server, st ->
                    val h = host(ip)
                    server?.let { h.services += it.take(80) }
                    st?.let { if ("camera" in it.lowercase() || "video" in it.lowercase()) h.tags += "upnp-camera"; h.services += it.take(80) }
                    publish("Smart-device announcements (SSDP)…")
                } }
                val md = async { mdns { ip, type, name ->
                    val h = host(ip)
                    h.services += type
                    if (h.name == null) h.name = name
                    if (type.startsWith("_rtsp") || type.startsWith("_onvif")) h.tags += "rtsp"
                    publish("Smart-device announcements (mDNS)…")
                } }
                listOf(ws, ss, md).awaitAll()
            }
            publish("Checking for video-stream ports…")
            coroutineScope {
                hosts.values.toList().filter { it.ip != gateway }.map { h ->
                    async {
                        if (rtspOpen(wifiNet, h.ip, 554) || rtspOpen(wifiNet, h.ip, 8554)) {
                            h.tags += "rtsp"; h.services += "RTSP video stream"
                        }
                    }
                }.awaitAll()
            }
            neighbours?.let { lookup ->
                publish("Reading device addresses (Shizuku)…")
                runCatching { lookup() }.getOrNull()?.forEach { (ip, mac) ->
                    hosts[ip]?.let { it.mac = mac; if (it.maker == null) it.maker = vendors.forMac(mac) }
                }
            }
        } finally {
            runCatching { lock.release() }
        }
        val now = SystemClock.elapsedRealtime()
        for (h in hosts.values) {
            emit(
                Observation(
                    key = "lan:${h.mac ?: h.ip}", radio = Radio.LAN, role = Role.HOST, timeMs = now,
                    patch = DevicePatch(
                        name = h.name ?: h.ip, address = h.mac ?: h.ip, vendor = h.maker, model = h.model,
                        services = h.services.toSet(), tags = h.tags.toSet(),
                        extra = mapOf("IP address" to h.ip) + (ssid?.let { mapOf("Network" to it) } ?: emptyMap()),
                    ),
                ),
            )
        }
        val others = hosts.keys.filter { it != gateway && it != local?.hostAddress }
        _progress.value = Progress(
            running = false, step = "Done", network = ssid, hosts = hosts.values.sortedBy { ipSortKey(it.ip) },
            isolated = others.isEmpty(),
        )
    }

    @Suppress("DEPRECATION")
    private fun ConnectivityManager.allNetworksCompat(): List<Network> = allNetworks.toList()

    private fun ipSortKey(ip: String) = ip.split('.').joinToString("") { it.padStart(3, '0') }

    private fun multicastSocket(net: Network, local: InetAddress?): MulticastSocket =
        MulticastSocket(null as java.net.SocketAddress?).apply {
            reuseAddress = true
            bind(InetSocketAddress(0))
            soTimeout = 500
            net.bindSocket(this)
            timeToLive = 4
            local?.let { runCatching { setInterface(it) } }
        }

    private suspend fun wsDiscovery(net: Network, local: InetAddress?, found: (String, Map<String, String>, String?) -> Unit) {
        val msg = """<?xml version="1.0" encoding="UTF-8"?>
<e:Envelope xmlns:e="http://www.w3.org/2003/05/soap-envelope" xmlns:w="http://schemas.xmlsoap.org/ws/2004/08/addressing" xmlns:d="http://schemas.xmlsoap.org/ws/2005/04/discovery" xmlns:dn="http://www.onvif.org/ver10/network/wsdl">
<e:Header><w:MessageID>uuid:${UUID.randomUUID()}</w:MessageID><w:To e:mustUnderstand="true">urn:schemas-xmlsoap-org:ws:2005:04:discovery</w:To><w:Action e:mustUnderstand="true">http://schemas.xmlsoap.org/ws/2005/04/discovery/Probe</w:Action></e:Header>
<e:Body><d:Probe><d:Types>dn:NetworkVideoTransmitter</d:Types></d:Probe></e:Body></e:Envelope>""".toByteArray()
        runCatching {
            multicastSocket(net, local).use { s ->
                val group = InetAddress.getByName("239.255.255.250")
                repeat(2) { s.send(DatagramPacket(msg, msg.size, group, 3702)); delay(150) }
                val buf = ByteArray(16 * 1024)
                val end = SystemClock.elapsedRealtime() + 3500
                while (SystemClock.elapsedRealtime() < end) {
                    val p = DatagramPacket(buf, buf.size)
                    try { s.receive(p) } catch (_: SocketTimeoutException) { continue }
                    val text = String(p.data, 0, p.length, Charsets.UTF_8)
                    if (!text.contains("ProbeMatch", ignoreCase = true)) continue
                    val scopes = HashMap<String, String>()
                    Regex("onvif://www\\.onvif\\.org/(name|hardware|mfr|manufacturer)/([^\\s<]+)").findAll(text).forEach {
                        val k = if (it.groupValues[1] == "manufacturer") "mfr" else it.groupValues[1]
                        scopes[k] = java.net.URLDecoder.decode(it.groupValues[2], "UTF-8").replace('_', ' ')
                    }
                    val xaddr = Regex("<[^>]*XAddrs>([^<]+)<").find(text)?.groupValues?.get(1)?.trim()?.split(' ')?.firstOrNull()
                    found(p.address.hostAddress ?: continue, scopes, xaddr)
                }
            }
        }
    }

    private suspend fun ssdp(net: Network, local: InetAddress?, found: (String, String?, String?) -> Unit) {
        val msg = ("M-SEARCH * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\nMAN: \"ssdp:discover\"\r\nMX: 2\r\nST: ssdp:all\r\n\r\n").toByteArray()
        runCatching {
            multicastSocket(net, local).use { s ->
                val group = InetAddress.getByName("239.255.255.250")
                repeat(2) { s.send(DatagramPacket(msg, msg.size, group, 1900)); delay(200) }
                val buf = ByteArray(4096)
                val end = SystemClock.elapsedRealtime() + 3500
                while (SystemClock.elapsedRealtime() < end) {
                    val p = DatagramPacket(buf, buf.size)
                    try { s.receive(p) } catch (_: SocketTimeoutException) { continue }
                    val text = String(p.data, 0, p.length, Charsets.UTF_8)
                    fun header(n: String) = Regex("(?im)^$n:\\s*(.+)$").find(text)?.groupValues?.get(1)?.trim()
                    found(p.address.hostAddress ?: continue, header("SERVER"), header("ST"))
                }
            }
        }
    }

    private suspend fun mdns(found: (String, String, String) -> Unit) {
        val nsd = context.getSystemService(NsdManager::class.java) ?: return
        val types = listOf(
            "_rtsp._tcp", "_onvif._tcp", "_http._tcp", "_googlecast._tcp", "_airplay._tcp", "_hap._tcp",
            "_ipp._tcp", "_raop._tcp", "_spotify-connect._tcp", "_amzn-wplay._tcp", "_androidtvremote2._tcp",
            "_matter._tcp", "_esphomelib._tcp", "_miio._udp", "_workstation._tcp", "_smb._tcp",
        )
        val executor = Executors.newSingleThreadExecutor()
        val listeners = ArrayList<NsdManager.DiscoveryListener>()
        for (type in types) {
            val l = object : NsdManager.DiscoveryListener {
                override fun onDiscoveryStarted(serviceType: String) {}
                override fun onDiscoveryStopped(serviceType: String) {}
                override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {}
                override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}
                override fun onServiceLost(info: NsdServiceInfo) {}
                override fun onServiceFound(info: NsdServiceInfo) { resolve(nsd, info, executor) { ip -> found(ip, type, info.serviceName) } }
            }
            runCatching { nsd.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, l); listeners += l }
        }
        delay(4_000)
        listeners.forEach { runCatching { nsd.stopServiceDiscovery(it) } }
        executor.shutdown()
    }

    @Suppress("DEPRECATION")
    private fun resolve(nsd: NsdManager, info: NsdServiceInfo, executor: java.util.concurrent.Executor, done: (String) -> Unit) {
        if (Build.VERSION.SDK_INT >= 34) {
            val cb = object : NsdManager.ServiceInfoCallback {
                override fun onServiceInfoCallbackRegistrationFailed(errorCode: Int) {}
                override fun onServiceUpdated(si: NsdServiceInfo) {
                    si.hostAddresses.firstOrNull { it is Inet4Address }?.hostAddress?.let(done)
                    runCatching { nsd.unregisterServiceInfoCallback(this) }
                }
                override fun onServiceLost() {}
                override fun onServiceInfoCallbackUnregistered() {}
            }
            runCatching { nsd.registerServiceInfoCallback(info, executor, cb) }
        } else {
            runCatching {
                nsd.resolveService(info, object : NsdManager.ResolveListener {
                    override fun onResolveFailed(si: NsdServiceInfo, errorCode: Int) {}
                    override fun onServiceResolved(si: NsdServiceInfo) { si.host?.hostAddress?.let(done) }
                })
            }
        }
    }

    private suspend fun rtspOpen(net: Network, ip: String, port: Int): Boolean = withTimeoutOrNull(2_000) {
        runCatching {
            Socket().use { s ->
                net.bindSocket(s)
                s.connect(InetSocketAddress(ip, port), 800)
                s.soTimeout = 800
                s.getOutputStream().write("OPTIONS rtsp://$ip:$port/ RTSP/1.0\r\nCSeq: 1\r\nUser-Agent: Proxima\r\n\r\n".toByteArray())
                val line = s.getInputStream().bufferedReader().readLine().orEmpty()
                line.startsWith("RTSP/")
            }
        }.getOrDefault(false)
    } ?: false
}
