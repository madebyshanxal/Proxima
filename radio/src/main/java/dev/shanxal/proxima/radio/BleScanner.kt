// SPDX-License-Identifier: GPL-3.0-or-later
package dev.shanxal.proxima.radio

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.os.ParcelUuid
import android.os.SystemClock
import androidx.core.util.isNotEmpty
import dev.shanxal.proxima.core.DevicePatch
import dev.shanxal.proxima.core.Source
import dev.shanxal.proxima.core.SourceStatus
import dev.shanxal.proxima.core.Observation
import dev.shanxal.proxima.core.Radio
import dev.shanxal.proxima.core.Role
import dev.shanxal.proxima.core.Vendors
import kotlin.math.abs

/**
 * One long-running Bluetooth Low Energy scan at the fastest setting, covering legacy and Bluetooth 5
 * extended advertising (including the long-range Coded PHY where supported). It is never restarted in
 * a loop: Android silently stops apps that start scans more than 5 times in 30 seconds.
 *
 * Devices that change their address every few minutes (phones, trackers) are linked to their previous
 * entry when a new address appears with the same broadcast fingerprint, close in time and signal.
 */
@SuppressLint("MissingPermission")
class BleScanner(
    context: android.content.Context,
    private val vendors: Vendors,
    private val emit: (Observation) -> Unit,
) : Source("Bluetooth LE") {

    private val adapter: BluetoothAdapter? = context.getSystemService(BluetoothManager::class.java)?.adapter
    @Volatile private var running = false
    @Volatile private var paused = false
    private var startedAt = 0L

    private class Link(var key: String, var mac: String, var lastSeen: Long, var rssi: Int)
    private val byFingerprint = HashMap<String, Link>()
    private val byMac = HashMap<String, String>()   // mac -> key

    private val callback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) = handle(result)
        override fun onBatchScanResults(results: MutableList<ScanResult>) = results.forEach(::handle)
        override fun onScanFailed(errorCode: Int) {
            running = false
            _status.value = SourceStatus(
                SourceStatus.State.ERROR,
                when (errorCode) {
                    SCAN_FAILED_APPLICATION_REGISTRATION_FAILED -> "Android refused the scan (too many restarts); it retries shortly"
                    SCAN_FAILED_FEATURE_UNSUPPORTED -> "This scan mode isn't supported"
                    else -> "Scan failed (code $errorCode)"
                },
            )
        }
    }

    val codedPhySupported: Boolean get() = adapter?.isLeCodedPhySupported == true
    val extendedSupported: Boolean get() = adapter?.isLeExtendedAdvertisingSupported == true

    override fun start() {
        paused = false
        startScan()
    }

    override fun stop() {
        paused = false
        stopScan()
        _status.value = SourceStatus.Off
    }

    /** Classic discovery and BLE can't run together: Classic pauses BLE for its round. */
    fun pause() { paused = true; stopScan() }
    fun resume() { if (paused) { paused = false; startScan() } }

    private fun startScan() {
        val a = adapter
        if (a == null) { _status.value = SourceStatus(SourceStatus.State.UNAVAILABLE, "No Bluetooth on this device"); return }
        if (!a.isEnabled) { _status.value = SourceStatus(SourceStatus.State.UNAVAILABLE, "Bluetooth is off"); return }
        if (running) return
        val scanner = a.bluetoothLeScanner ?: return
        val extended = extendedSupported || codedPhySupported
        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .setCallbackType(ScanSettings.CALLBACK_TYPE_ALL_MATCHES)
            .setMatchMode(ScanSettings.MATCH_MODE_AGGRESSIVE)
            .setNumOfMatches(ScanSettings.MATCH_NUM_MAX_ADVERTISEMENT)
            .setReportDelay(0)
            .apply { if (extended) { setLegacy(false); setPhy(ScanSettings.PHY_LE_ALL_SUPPORTED) } }
            .build()
        runCatching { scanner.startScan(null, settings, callback) }
            .onSuccess {
                running = true
                startedAt = SystemClock.elapsedRealtime()
                _status.value = SourceStatus(
                    SourceStatus.State.RUNNING,
                    if (extended) "Fast scan, Bluetooth 5 extended" + (if (codedPhySupported) " + long range" else "") else "Fast scan",
                )
            }
            .onFailure { _status.value = SourceStatus(SourceStatus.State.ERROR, it.message ?: "Couldn't start the scan") }
    }

    private fun stopScan() {
        if (!running) return
        running = false
        runCatching { adapter?.bluetoothLeScanner?.stopScan(callback) }
    }

    private var bondedCache: Set<String> = emptySet()
    private var bondedAt = 0L

    /** Bonded addresses, refreshed at most every 10 s (it's a system call). */
    private fun bonded(now: Long): Set<String> {
        if (now - bondedAt > 10_000) {
            bondedAt = now
            bondedCache = runCatching { adapter?.bondedDevices?.map { it.address }?.toSet() }.getOrNull().orEmpty()
        }
        return bondedCache
    }

    private fun handle(r: ScanResult) {
        val mac = r.device?.address ?: return
        val now = SystemClock.elapsedRealtime()
        val rec = r.scanRecord
        val mfr = rec?.manufacturerSpecificData
        val companyId = if (mfr != null && mfr.isNotEmpty()) mfr.keyAt(0) else null
        val mfrData = companyId?.let { mfr?.get(it) }
        val services = rec?.serviceUuids.orEmpty().map { short(it) }.toSortedSet()
        val serviceData = rec?.serviceData?.keys.orEmpty().map { short(it) }
        val name = rec?.deviceName ?: runCatching { r.device.name }.getOrNull()
        val tx = r.txPower.takeIf { it != ScanResult.TX_POWER_NOT_PRESENT } ?: rec?.txPowerLevel?.takeIf { it != Int.MIN_VALUE }

        val type = addressType(r.device, mac)
        val key = keyFor(mac, type, now, r.rssi, fingerprint(companyId, mfrData, services, name, tx))
        val tags = HashSet<String>()
        tracker(companyId, mfrData, services + serviceData)?.let { tags += "tracker:$it" }
        if (!r.isConnectable) tags += "non-connectable"
        val vendor = companyId?.let { vendors.forCompany(it) } ?: vendors.forMac(mac)

        emit(
            Observation(
                key = key, radio = Radio.BLE, role = Role.ADVERTISER, timeMs = now, rssi = r.rssi,
                freqMhz = 2440, txPowerDbm = tx,
                patch = DevicePatch(
                    name = name,
                    address = mac,
                    vendor = vendor,
                    services = (services + serviceData).toSet(),
                    tags = tags,
                    bonded = mac in bonded(now),
                    extra = buildMap {
                        put("PHY", phyName(r.primaryPhy) + if (r.secondaryPhy != ScanResult.PHY_UNUSED) " / " + phyName(r.secondaryPhy) else "")
                        if (r.periodicAdvertisingInterval > 0) put("Periodic interval", "${r.periodicAdvertisingInterval * 1.25} ms")
                        put("Address type", type)
                        companyId?.let { put("Company ID", "0x%04X".format(it)) }
                    },
                ),
            ),
        )
    }

    /** Returns a stable key, linking a rotated address to its previous entry when it fits. */
    private fun keyFor(mac: String, type: String, now: Long, rssi: Int, fp: String?): String {
        byMac[mac]?.let { key ->
            if (fp != null) byFingerprint[fp]?.takeIf { it.key == key }?.let { it.lastSeen = now; it.rssi = rssi; it.mac = mac }
            return key
        }
        val randomPrivate = type == PRIVATE
        if (randomPrivate && fp != null) {
            val link = byFingerprint[fp]
            if (link != null && link.mac != mac && now - link.lastSeen in 0..15_000 && abs(link.rssi - rssi) <= 10) {
                byMac[mac] = link.key
                link.mac = mac; link.lastSeen = now; link.rssi = rssi
                return link.key
            }
        }
        val key = "ble:${mac.lowercase()}"
        byMac[mac] = key
        if (fp != null) byFingerprint[fp] = Link(key, mac, now, rssi)
        if (byMac.size > 5000) { byMac.clear(); byFingerprint.clear() }
        return key
    }

    companion object {
        private fun short(u: ParcelUuid): String {
            val s = u.uuid.toString()
            return if (s.endsWith("-0000-1000-8000-00805f9b34fb")) s.substring(4, 8).uppercase() else s
        }

        fun phyName(p: Int) = when (p) {
            BluetoothDevice.PHY_LE_1M -> "1M"
            BluetoothDevice.PHY_LE_2M -> "2M"
            BluetoothDevice.PHY_LE_CODED -> "Coded (long range)"
            else -> "?"
        }

        const val PRIVATE = "Random (private, rotates)"

        /**
         * Android 15+ reports public vs random; a random address's top two bits then say whether it is
         * static (11) or private (01 resolvable, 00 non-resolvable). Older Android can't tell public from
         * random, so only addresses that look private by their bits are treated as rotating.
         */
        fun addressType(dev: BluetoothDevice?, mac: String): String {
            val b = mac.take(2).toIntOrNull(16) ?: return "Unknown"
            val top = b shr 6
            if (android.os.Build.VERSION.SDK_INT >= 35 && dev != null) {
                return when (runCatching { dev.addressType }.getOrDefault(BluetoothDevice.ADDRESS_TYPE_UNKNOWN)) {
                    BluetoothDevice.ADDRESS_TYPE_PUBLIC -> "Public"
                    BluetoothDevice.ADDRESS_TYPE_RANDOM -> if (top == 0b11) "Random (static)" else PRIVATE
                    else -> if (top == 0b01) PRIVATE else "Unknown"
                }
            }
            return if (top == 0b01) PRIVATE else "Public or static"
        }

        fun fingerprint(company: Int?, data: ByteArray?, services: Set<String>, name: String?, tx: Int?): String? {
            if (company == null && services.isEmpty() && name == null) return null
            // only the payload type and length: the rest of many payloads changes with the address
            val head = data?.let { d -> "${d.size}:" + d.take(2).joinToString("") { "%02x".format(it) } }
            return listOf(company, head, services.joinToString(","), name, tx).joinToString("|")
        }

        /** Known tracker broadcasts. */
        fun tracker(company: Int?, data: ByteArray?, services: Collection<String>): String? = when {
            company == 0x004C && data != null && data.isNotEmpty() && (data[0].toInt() and 0xff) == 0x12 -> "Find My (AirTag or accessory)"
            "FD5A" in services -> "Samsung SmartTag"
            "FEED" in services || "FEEC" in services -> "Tile"
            "FE33" in services -> "Chipolo"
            "FEAA" in services && company == null -> "Find Hub / Eddystone"
            "FCB2" in services -> "Find Hub network tag"
            "FE2C" in services && company == 0x00E0 -> "Google Fast Pair"
            else -> null
        }
    }
}
