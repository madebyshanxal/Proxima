// SPDX-License-Identifier: GPL-3.0-or-later
package dev.shanxal.proxima.radio

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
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
 * Classic Bluetooth discovery. Only devices set to visible answer. A discovery round takes about
 * 12 seconds and pauses the BLE scan, so rounds alternate with BLE: one round, then [gapMs] of BLE.
 */
@SuppressLint("MissingPermission")
class ClassicScanner(
    private val context: Context,
    private val vendors: Vendors,
    private val ble: BleScanner,
    private val emit: (Observation) -> Unit,
) : Source("Classic Bluetooth") {

    private val adapter: BluetoothAdapter? = context.getSystemService(BluetoothManager::class.java)?.adapter
    private var scope: CoroutineScope? = null
    private var receiver: BroadcastReceiver? = null
    @Volatile var gapMs = 30_000L

    override fun start() {
        if (scope != null) return
        val a = adapter ?: run { _status.value = SourceStatus(SourceStatus.State.UNAVAILABLE, "No Bluetooth"); return }
        val r = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                if (i.action != BluetoothDevice.ACTION_FOUND) return
                val dev = i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java) ?: return
                val rssi = i.getShortExtra(BluetoothDevice.EXTRA_RSSI, Short.MIN_VALUE).toInt().takeIf { it > -127 && it < 20 }
                val name = i.getStringExtra(BluetoothDevice.EXTRA_NAME) ?: runCatching { dev.name }.getOrNull()
                val cls = i.getParcelableExtra(BluetoothDevice.EXTRA_CLASS, BluetoothClass::class.java)
                emit(
                    Observation(
                        key = "bt:${dev.address.lowercase()}", radio = Radio.CLASSIC, role = Role.PEER,
                        timeMs = SystemClock.elapsedRealtime(), rssi = rssi, freqMhz = 2440,
                        patch = DevicePatch(
                            name = name, address = dev.address, vendor = vendors.forMac(dev.address),
                            model = cls?.let { classLabel(it) },
                            bonded = dev.bondState == BluetoothDevice.BOND_BONDED,
                        ),
                    ),
                )
            }
        }
        receiver = r
        ContextCompat.registerReceiver(context, r, IntentFilter(BluetoothDevice.ACTION_FOUND), ContextCompat.RECEIVER_EXPORTED)
        val s = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        scope = s
        s.launch {
            // let the BLE scan get going before the first Classic round pauses it
            _status.value = SourceStatus(SourceStatus.State.RUNNING, "First discovery round in 10 s")
            delay(10_000)
            while (isActive) {
                if (!a.isEnabled) {
                    _status.value = SourceStatus(SourceStatus.State.UNAVAILABLE, "Bluetooth is off")
                    delay(5_000); continue
                }
                _status.value = SourceStatus(SourceStatus.State.RUNNING, "Discovery round (about 12 s)")
                ble.pause()
                val ok = runCatching { a.startDiscovery() }.getOrDefault(false)
                delay(12_500)
                runCatching { a.cancelDiscovery() }
                ble.resume()
                _status.value = SourceStatus(
                    if (ok) SourceStatus.State.RUNNING else SourceStatus.State.ERROR,
                    if (ok) "Next round in ${gapMs / 1000} s" else "Android refused discovery",
                )
                delay(gapMs)
            }
        }
    }

    override fun stop() {
        scope?.cancel(); scope = null
        runCatching { adapter?.cancelDiscovery() }
        ble.resume()
        receiver?.let { runCatching { context.unregisterReceiver(it) } }
        receiver = null
        _status.value = SourceStatus.Off
    }

    companion object {
        fun classLabel(c: BluetoothClass): String = when (c.majorDeviceClass) {
            BluetoothClass.Device.Major.AUDIO_VIDEO -> when (c.deviceClass) {
                BluetoothClass.Device.AUDIO_VIDEO_VIDEO_CAMERA, BluetoothClass.Device.AUDIO_VIDEO_CAMCORDER -> "Video camera"
                BluetoothClass.Device.AUDIO_VIDEO_VIDEO_MONITOR, BluetoothClass.Device.AUDIO_VIDEO_VIDEO_DISPLAY_AND_LOUDSPEAKER -> "Display"
                BluetoothClass.Device.AUDIO_VIDEO_WEARABLE_HEADSET, BluetoothClass.Device.AUDIO_VIDEO_HEADPHONES -> "Headphones"
                BluetoothClass.Device.AUDIO_VIDEO_LOUDSPEAKER -> "Speaker"
                BluetoothClass.Device.AUDIO_VIDEO_CAR_AUDIO -> "Car audio"
                else -> "Audio/video"
            }
            BluetoothClass.Device.Major.PHONE -> "Phone"
            BluetoothClass.Device.Major.COMPUTER -> "Computer"
            BluetoothClass.Device.Major.PERIPHERAL -> "Keyboard/mouse"
            BluetoothClass.Device.Major.IMAGING -> "Imaging (camera/printer)"
            BluetoothClass.Device.Major.WEARABLE -> "Wearable"
            BluetoothClass.Device.Major.TOY -> "Toy"
            BluetoothClass.Device.Major.HEALTH -> "Health device"
            BluetoothClass.Device.Major.NETWORKING -> "Network device"
            else -> "Bluetooth device"
        }
    }
}
