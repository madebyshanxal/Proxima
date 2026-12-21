// SPDX-License-Identifier: GPL-3.0-or-later
package dev.shanxal.proxima.core

/**
 * Rates how likely a device is to be a hidden camera, bug or tracker. Each rule adds points and a
 * plain-words reason. This is a ranking aid, not proof: the reasons are always shown.
 */
class DefaultScorer : SuspicionScorer {

    override fun score(device: Device, all: Map<String, Device>, sessionStartMs: Long): Suspicion {
        var score = 0
        val reasons = ArrayList<String>(4)
        fun add(points: Int, reason: String) { score += points; reasons += reason }

        val vendor = device.vendor.orEmpty()
        val name = listOfNotNull(device.name, device.ssid, device.model).joinToString(" ")

        if (CAMERA_VENDORS.any { vendor.contains(it, ignoreCase = true) }) add(35, "Camera maker ($vendor)")
        else if (IOT_MODULE_VENDORS.any { vendor.contains(it, ignoreCase = true) }) add(10, "Smart-device Wi-Fi module ($vendor)")

        if (CAMERA_NAME.containsMatchIn(name)) add(30, "Camera-style name")
        if ("onvif" in device.tags) add(45, "Answers camera discovery (ONVIF)")
        if ("rtsp" in device.tags) add(40, "Has a video-stream port (RTSP)")
        if (device.tags.any { it.startsWith("tracker:") }) {
            add(35, "Tracker (${device.tags.first { it.startsWith("tracker:") }.removePrefix("tracker:")})")
        }
        if (device.hidden && device.role == Role.ACCESS_POINT) add(10, "Hidden network")
        if (device.role == Role.CLIENT && device.upRate > 20_000 && device.upRate > device.downRate * 3) {
            add(30, "Uploads continuously (${Units.bytesPerSec(device.upRate)})")
        }
        if ("motion-test" in device.tags) add(40, "Traffic changed with the motion test")
        // closeness and newness only matter for devices that already show a sign of being a camera, bug or tracker
        device.range?.let { if (score > 0 && it.distanceM < 2.5 && device.radio != Radio.LAN) add(10, "Very close to you") }
        if (device.firstSeenMs > sessionStartMs + 60_000 && score > 0) add(5, "Appeared after the check started")
        return Suspicion(score.coerceAtMost(100), reasons)
    }

    companion object {
        val CAMERA_VENDORS = listOf(
            "Hikvision", "Dahua", "Ezviz", "Imou", "Reolink", "Amcrest", "Foscam", "Wyze", "Arlo", "Uniview",
            "Hanwha", "Axis Communications", "Vivotek", "YI Technology", "Tapo", "Annke", "Swann", "Lorex",
            "Zmodo", "Eufy", "Anker Innovations", "Ring LLC", "Blink", "Hichip", "Shenzhen Bilian", "Xiongmai",
            "Tuya", "V380",
        )
        val IOT_MODULE_VENDORS = listOf("Espressif", "Beken", "Realtek", "Bouffalo", "Ai-Thinker", "Telink", "Silicon Labs")
        val CAMERA_NAME = Regex(
            "(?i)(cam(?![a-z])|camera|ipc|dvr|nvr|spy|hidden|mini.?cam|hdcam|wificam|v380|yoosee|arlo_vmb|ntgr_vmb|" +
                "ezviz|hik|dahua|imou|reolink|wyze|tapo_c|blink|ring-|lookcam|icsee|cloudedge|mipc|carecam)",
        )
    }
}
