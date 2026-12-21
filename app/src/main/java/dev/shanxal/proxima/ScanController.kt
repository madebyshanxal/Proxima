// SPDX-License-Identifier: GPL-3.0-or-later
package dev.shanxal.proxima

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import dev.shanxal.proxima.core.Device
import dev.shanxal.proxima.core.Radio
import dev.shanxal.proxima.shizuku.ShizukuBridge
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** Starts and stops every source together, and points them at the device being homed in on. */
class ScanController(private val context: Context, private val g: AppGraph) {

    private val _scanning = MutableStateFlow(false)
    val scanning: StateFlow<Boolean> = _scanning.asStateFlow()

    private val _focus = MutableStateFlow<String?>(null)
    val focus: StateFlow<String?> = _focus.asStateFlow()

    /** Switch Android's scan limit off through Shizuku while scanning (restored on stop). */
    val autoUnthrottle = MutableStateFlow(true)
    /** Use the USB adapter whenever it's plugged in. */
    val useAdapter = MutableStateFlow(true)

    @Volatile private var restoreThrottle: Boolean? = null

    fun start() {
        if (_scanning.value) return
        _scanning.value = true
        ContextCompat.startForegroundService(context, Intent(context, ScanService::class.java))
        g.sensors.start()
        g.wifi.start()
        g.ble.start()
        g.wifiDirect.start()
        g.scope.launch {
            if (g.settings.settings.first().classicScan) g.classic.start()
            if (autoUnthrottle.value && g.shizuku.state.value == ShizukuBridge.State.READY) {
                val before = g.shizuku.scanThrottleEnabled()
                if (before == true && g.shizuku.setScanThrottle(false)) restoreThrottle = true
            }
        }
        if (useAdapter.value && g.monitor.findAdapter() != null) g.monitor.start()
    }

    fun stop() {
        if (!_scanning.value) return
        _scanning.value = false
        focus(null as Device?)
        g.wifi.stop(); g.ble.stop(); g.classic.stop(); g.wifiDirect.stop(); g.monitor.stop()
        g.channelSounding.stop()
        g.sensors.stop()
        restoreThrottle?.let { enabled ->
            restoreThrottle = null
            g.scope.launch { g.shizuku.setScanThrottle(enabled) }
        }
        context.stopService(Intent(context, ScanService::class.java))
    }

    fun setClassic(enabled: Boolean) {
        if (!_scanning.value) return
        if (enabled) g.classic.start() else g.classic.stop()
    }

    fun setAdapter(enabled: Boolean) {
        useAdapter.value = enabled
        if (!_scanning.value) return
        if (enabled) g.monitor.start() else g.monitor.stop()
    }

    /** Homing: prioritise one device. The adapter stays on its channel; RTT pings it 4× a second. */
    fun focus(device: Device?) {
        val key = device?.key
        _focus.value = key
        g.wifi.focusKey = key
        g.ble.focusKey = key
        g.monitor.focusKey = key
        val ch = device?.channel?.takeIf { device.radio == Radio.WIFI }
        g.monitor.lockChannel(ch)
        // Classic discovery interrupts BLE for 12 s at a time: pause it while homing on a BLE device
        if (device?.radio == Radio.BLE) g.classic.stop()
        else if (device == null && _scanning.value) g.scope.launch { if (g.settings.settings.first().classicScan) g.classic.start() }
    }
}
