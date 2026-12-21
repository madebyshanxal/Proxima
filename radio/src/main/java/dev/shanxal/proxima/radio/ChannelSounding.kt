// SPDX-License-Identifier: GPL-3.0-or-later
package dev.shanxal.proxima.radio

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.ranging.RangingCapabilities
import android.ranging.RangingData
import android.ranging.RangingDevice
import android.ranging.RangingManager
import android.ranging.RangingPreference
import android.ranging.RangingSession
import android.ranging.ble.cs.BleCsRangingParams
import android.ranging.raw.RawInitiatorRangingConfig
import android.ranging.raw.RawRangingDevice
import androidx.annotation.RequiresApi
import dev.shanxal.proxima.core.Method
import dev.shanxal.proxima.core.Observation
import dev.shanxal.proxima.core.Radio
import dev.shanxal.proxima.core.Role
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.UUID
import java.util.concurrent.Executors

/**
 * Bluetooth Channel Sounding through Android 16's Ranging module (API 36). Sub-metre distances, but the
 * other device must support Channel Sounding (as reflector) and in practice be paired with the phone,
 * so this works only with your own compatible gadgets. Foreground only (Android's rule).
 */
class ChannelSounding(private val context: Context, private val emit: (Observation) -> Unit) {

    enum class Availability { UNSUPPORTED_ANDROID, CHECKING, NOT_SUPPORTED, DISABLED, AVAILABLE }

    private val _availability = MutableStateFlow(
        if (Build.VERSION.SDK_INT >= 36) Availability.CHECKING else Availability.UNSUPPORTED_ANDROID,
    )
    val availability: StateFlow<Availability> = _availability

    private val _active = MutableStateFlow<String?>(null)
    /** The device key being ranged, if any. */
    val active: StateFlow<String?> = _active

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message

    private val executor = Executors.newSingleThreadExecutor()
    private var session: Any? = null   // RangingSession on API 36+
    private var capsCallback: Any? = null

    fun checkCapabilities() {
        if (Build.VERSION.SDK_INT < 36) return
        registerCaps()
    }

    @RequiresApi(36)
    private fun registerCaps() {
        val rm = context.getSystemService(RangingManager::class.java) ?: run {
            _availability.value = Availability.NOT_SUPPORTED; return
        }
        val cb = RangingManager.RangingCapabilitiesCallback { caps: RangingCapabilities ->
            _availability.value = when (caps.technologyAvailability[RangingManager.BLE_CS]) {
                RangingCapabilities.ENABLED -> Availability.AVAILABLE
                RangingCapabilities.DISABLED_USER, RangingCapabilities.DISABLED_REGULATORY,
                RangingCapabilities.DISABLED_USER_RESTRICTIONS -> Availability.DISABLED
                else -> Availability.NOT_SUPPORTED
            }
        }
        capsCallback = cb
        runCatching { rm.registerCapabilitiesCallback(executor, cb) }
            .onFailure { _availability.value = Availability.NOT_SUPPORTED }
    }

    /** Starts ranging to a paired Bluetooth device; results arrive as observations for [key]. */
    @SuppressLint("MissingPermission")
    fun start(key: String, address: String) {
        if (Build.VERSION.SDK_INT < 36) return
        stop()
        startApi36(key, address)
    }

    @RequiresApi(36)
    @SuppressLint("MissingPermission")
    private fun startApi36(key: String, address: String) {
        val rm = context.getSystemService(RangingManager::class.java) ?: return
        val peer = RangingDevice.Builder().setUuid(UUID.nameUUIDFromBytes(address.toByteArray())).build()
        val params = BleCsRangingParams.Builder(address)
            .setRangingUpdateRate(RawRangingDevice.UPDATE_RATE_FREQUENT)
            .setLocationType(BleCsRangingParams.LOCATION_TYPE_INDOOR)
            .build()
        val raw = RawRangingDevice.Builder().setRangingDevice(peer).setCsRangingParams(params).build()
        val config = RawInitiatorRangingConfig.Builder().addRawRangingDevice(raw).build()
        val pref = RangingPreference.Builder(RangingPreference.DEVICE_ROLE_INITIATOR, config).build()
        val cb = object : RangingSession.Callback {
            override fun onOpened() { _message.value = "Channel Sounding started" }
            override fun onOpenFailed(reason: Int) { _message.value = reasonText(reason); _active.value = null }
            override fun onStarted(device: RangingDevice, technology: Int) {}
            override fun onStopped(device: RangingDevice, technology: Int) {}
            override fun onClosed(reason: Int) {
                if (reason != RangingSession.Callback.REASON_LOCAL_REQUEST) _message.value = reasonText(reason)
                _active.value = null
            }
            override fun onResults(device: RangingDevice, data: RangingData) {
                val d = data.distance?.measurement ?: return
                emit(
                    Observation(
                        key = key, radio = Radio.BLE, role = Role.ADVERTISER, timeMs = SystemClock.elapsedRealtime(),
                        rssi = if (data.hasRssi()) data.rssi else null,
                        rangeM = d,
                        rangeStdM = if (Build.VERSION.SDK_INT >= 37 && data.hasDistanceStandardDeviation()) data.distanceStandardDeviationMeters else 0.5,
                        rangeMethod = Method.CHANNEL_SOUNDING,
                    ),
                )
            }
        }
        runCatching {
            val s: RangingSession = rm.createRangingSession(executor, cb) ?: error("no session")
            session = s
            s.start(pref)
            _active.value = key
        }.onFailure { _message.value = "Couldn't start Channel Sounding: ${it.message}"; _active.value = null }
    }

    @SuppressLint("MissingPermission")
    fun stop() {
        if (Build.VERSION.SDK_INT >= 36) {
            (session as? RangingSession)?.let { s -> runCatching { s.stop() }; runCatching { s.close() } }
        }
        session = null
        _active.value = null
    }

    private fun reasonText(reason: Int): String = when (reason) {
        RangingSession.Callback.REASON_NO_PEERS_FOUND -> "The device didn't answer. It must support Channel Sounding and be paired."
        RangingSession.Callback.REASON_UNSUPPORTED -> "This device or phone doesn't support Channel Sounding."
        RangingSession.Callback.REASON_SYSTEM_POLICY -> "Android stopped ranging (app in background or battery saver)."
        RangingSession.Callback.REASON_REMOTE_REQUEST -> "The other device stopped ranging."
        else -> "Channel Sounding stopped."
    }
}
