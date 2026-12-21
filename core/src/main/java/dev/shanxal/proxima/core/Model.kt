// SPDX-License-Identifier: GPL-3.0-or-later
package dev.shanxal.proxima.core

import kotlinx.serialization.Serializable

/** Which radio a device was heard on. */
enum class Radio { WIFI, BLE, CLASSIC, WIFI_DIRECT, LAN }

/** What the device is in its network. */
enum class Role { ACCESS_POINT, CLIENT, ADVERTISER, PEER, HOST }

/** Which antenna heard it: the phone's own radio or the USB adapter. They are calibrated separately. */
enum class Receiver { PHONE, DONGLE }

/** How a distance was measured. */
enum class Method { RTT, CHANNEL_SOUNDING, RSSI }

/**
 * One reading or description of a device from any source. Every source (phone Wi-Fi, BLE, Classic,
 * Wi-Fi Direct, the USB adapter, RTT, Channel Sounding, the network check) emits these; the registry
 * merges them into [Device]s.
 */
data class Observation(
    /** Stable device key, e.g. "wifi:aa:bb:cc:dd:ee:ff", "ble:<fingerprint>", "bt:<mac>". */
    val key: String,
    val radio: Radio,
    val role: Role,
    /** elapsedRealtime of the reading. */
    val timeMs: Long,
    /** Signal strength in dBm, when this observation carries one. */
    val rssi: Int? = null,
    val receiver: Receiver = Receiver.PHONE,
    val freqMhz: Int? = null,
    /** A direct distance measurement (RTT or Channel Sounding). */
    val rangeM: Double? = null,
    val rangeStdM: Double? = null,
    val rangeMethod: Method? = null,
    /** The device's own advertised transmit power (BLE), used for the 1 m reference. */
    val txPowerDbm: Int? = null,
    /** Bytes the device sent (uplink) / received (downlink) in this observation (monitor mode). */
    val bytesUp: Long = 0,
    val bytesDown: Long = 0,
    /** Descriptive fields to merge into the device; null fields are left unchanged. */
    val patch: DevicePatch? = null,
)

/** Descriptive fields; null means "unknown in this observation", never "clear". */
data class DevicePatch(
    val name: String? = null,
    val hidden: Boolean? = null,
    val ssid: String? = null,
    val address: String? = null,
    val vendor: String? = null,
    val model: String? = null,
    val channel: Int? = null,
    val widthMhz: Int? = null,
    val standard: String? = null,
    val security: String? = null,
    val rttCapable: Boolean? = null,
    val csCapable: Boolean? = null,
    val bonded: Boolean? = null,
    /** For a Wi-Fi client: the BSSID of the access point it talks to. */
    val associatedTo: String? = null,
    val probedSsids: Set<String>? = null,
    val services: Set<String>? = null,
    val tags: Set<String>? = null,
    val extra: Map<String, String>? = null,
    /** Group key: band entries of one physical router (same MLD or neighbouring BSSIDs). */
    val group: String? = null,
)

/** The combined distance estimate for a device. */
data class Range(
    val distanceM: Double,
    val lowM: Double,
    val highM: Double,
    val method: Method,
    /** Smoothed signal strength (dBm). */
    val smoothedRssi: Double?,
    /** Signal trend in dB per second (positive = getting closer). */
    val trendDbPerSec: Double,
    val updatedMs: Long,
)

/** Why a device looks suspicious in a room check. */
data class Suspicion(val score: Int, val reasons: List<String>) {
    val level: Level get() = when {
        score >= 60 -> Level.HIGH
        score >= 30 -> Level.MEDIUM
        score > 0 -> Level.LOW
        else -> Level.NONE
    }
    enum class Level { NONE, LOW, MEDIUM, HIGH }
}

/** A merged device as shown in the app. Immutable snapshot. */
data class Device(
    val key: String,
    val radio: Radio,
    val role: Role,
    val firstSeenMs: Long,
    val lastSeenMs: Long,
    val sightings: Int,
    val name: String?,
    val hidden: Boolean,
    val ssid: String?,
    val address: String?,
    val vendor: String?,
    val model: String?,
    val channel: Int?,
    val freqMhz: Int?,
    val widthMhz: Int?,
    val standard: String?,
    val security: String?,
    val rttCapable: Boolean,
    val csCapable: Boolean,
    val bonded: Boolean,
    val associatedTo: String?,
    val probedSsids: Set<String>,
    val services: Set<String>,
    val tags: Set<String>,
    val extra: Map<String, String>,
    val group: String?,
    val lastRssi: Int?,
    val lastReceiver: Receiver,
    val txPowerDbm: Int?,
    val bytesUp: Long,
    val bytesDown: Long,
    /** Recent uplink rate in bytes per second (monitor mode). */
    val upRate: Double,
    val downRate: Double,
    val range: Range?,
    val suspicion: Suspicion,
) {
    /** The best label to show. */
    val title: String
        get() = name?.takeIf { it.isNotBlank() }
            ?: ssid?.takeIf { it.isNotBlank() }
            ?: if (hidden) "‹hidden›" else model ?: vendor?.let { "$it device" } ?: address ?: key
}

/** A saved room check. */
@Serializable
data class RoomCheck(
    val id: String,
    val startedAtEpochMs: Long,
    val label: String,
    val durationSec: Int,
    val devices: List<SavedDevice>,
)

@Serializable
data class SavedDevice(
    val key: String,
    val radio: String,
    val role: String,
    val title: String,
    val vendor: String? = null,
    val address: String? = null,
    val distanceM: Double? = null,
    val method: String? = null,
    val rssi: Int? = null,
    val score: Int = 0,
    val reasons: List<String> = emptyList(),
)
