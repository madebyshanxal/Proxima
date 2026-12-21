// SPDX-License-Identifier: GPL-3.0-or-later
package dev.shanxal.proxima.monitor

/**
 * Minimal 802.11 MAC header parser for passive monitoring: who sent a frame, to which network, which
 * direction, and the network names in beacons, probes and association requests. Payloads (encrypted or
 * not) are never inspected beyond management information elements.
 */
object FrameParser {

    enum class Kind { BEACON, PROBE_REQUEST, PROBE_RESPONSE, ASSOC_REQUEST, REASSOC_REQUEST, OTHER_MGMT, DATA, CONTROL }

    data class Frame(
        val kind: Kind,
        /** Transmitter address (who sent it), lowercase "aa:bb:..". Null for frames without one (ACK, CTS). */
        val transmitter: String?,
        val receiver: String?,
        /** The network (BSSID) the frame belongs to, when known. */
        val bssid: String?,
        /** For data frames: true when a client sent it towards the access point (uplink). */
        val uplink: Boolean?,
        /** SSID from beacons, probe responses, probe/association requests. Empty string = hidden/wildcard. */
        val ssid: String?,
        /** DS Parameter Set channel from beacons/probe responses. */
        val channel: Int?,
        val length: Int,
        /** Protected (encrypted) data frame. */
        val protected: Boolean,
    )

    fun mac(b: ByteArray, off: Int): String {
        val sb = StringBuilder(17)
        for (i in 0 until 6) {
            if (i > 0) sb.append(':')
            val v = b[off + i].toInt() and 0xff
            sb.append(HEX[v shr 4]).append(HEX[v and 0xf])
        }
        return sb.toString()
    }

    private val HEX = "0123456789abcdef".toCharArray()

    fun parse(b: ByteArray, len: Int = b.size): Frame? {
        if (len < 10) return null
        val fc0 = b[0].toInt() and 0xff
        val fc1 = b[1].toInt() and 0xff
        val type = (fc0 shr 2) and 0x3
        val subtype = (fc0 shr 4) and 0xf
        val toDs = fc1 and 0x1 != 0
        val fromDs = fc1 and 0x2 != 0
        val protected = fc1 and 0x40 != 0
        val a1 = mac(b, 4)
        when (type) {
            0 -> { // management
                if (len < 24) return null
                val a2 = mac(b, 10)
                val a3 = mac(b, 16)
                val kind = when (subtype) {
                    8 -> Kind.BEACON
                    4 -> Kind.PROBE_REQUEST
                    5 -> Kind.PROBE_RESPONSE
                    0 -> Kind.ASSOC_REQUEST
                    2 -> Kind.REASSOC_REQUEST
                    else -> Kind.OTHER_MGMT
                }
                val ieStart = when (kind) {
                    Kind.BEACON, Kind.PROBE_RESPONSE -> 24 + 12
                    Kind.PROBE_REQUEST -> 24
                    Kind.ASSOC_REQUEST -> 24 + 4
                    Kind.REASSOC_REQUEST -> 24 + 10
                    else -> -1
                }
                var ssid: String? = null
                var channel: Int? = null
                if (ieStart in 0 until len) {
                    var p = ieStart
                    while (p + 2 <= len) {
                        val id = b[p].toInt() and 0xff
                        val l = b[p + 1].toInt() and 0xff
                        if (p + 2 + l > len) break
                        when (id) {
                            0 -> ssid = decodeSsid(b, p + 2, l)
                            3 -> if (l >= 1) channel = b[p + 2].toInt() and 0xff
                        }
                        p += 2 + l
                    }
                }
                return Frame(kind, a2, a1, a3, null, ssid, channel, len, protected)
            }
            2 -> { // data
                if (len < 24) return null
                val a2 = mac(b, 10)
                val a3 = mac(b, 16)
                return when {
                    toDs && !fromDs -> Frame(Kind.DATA, a2, a1, a1, true, null, null, len, protected)     // STA -> AP
                    !toDs && fromDs -> Frame(Kind.DATA, a2, a1, a2, false, null, null, len, protected)    // AP -> STA
                    !toDs && !fromDs -> Frame(Kind.DATA, a2, a1, a3, null, null, null, len, protected)    // ad hoc / direct
                    else -> Frame(Kind.DATA, a2, a1, null, null, null, null, len, protected)              // WDS / mesh
                }
            }
            1 -> { // control: only RTS / BlockAck(Req) / PS-Poll carry a transmitter address
                val hasTa = subtype == 11 || subtype == 8 || subtype == 9 || subtype == 10
                return Frame(Kind.CONTROL, if (hasTa && len >= 16) mac(b, 10) else null, a1, null, null, null, null, len, protected)
            }
            else -> return null
        }
    }

    private fun decodeSsid(b: ByteArray, off: Int, l: Int): String {
        if (l == 0) return ""
        var allZero = true
        for (i in 0 until l) if (b[off + i].toInt() != 0) { allZero = false; break }
        if (allZero) return ""   // hidden networks often beacon a zero-filled SSID
        return String(b, off, l, Charsets.UTF_8)
    }

    fun isMulticast(mac: String?): Boolean {
        if (mac == null) return true
        val first = mac.substring(0, 2).toIntOrNull(16) ?: return true
        return first and 0x01 != 0
    }
}
