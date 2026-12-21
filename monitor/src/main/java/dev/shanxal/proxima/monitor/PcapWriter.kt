// SPDX-License-Identifier: GPL-3.0-or-later
package dev.shanxal.proxima.monitor

import java.io.BufferedOutputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Writes received frames to a classic .pcap file with a radiotap header per frame (link type 127,
 * IEEE 802.11 + radiotap), carrying the channel frequency and the signal strength in dBm, so Wireshark
 * shows both. Stops writing at [maxBytes].
 */
class PcapWriter(out: OutputStream, private val maxBytes: Long = 200L * 1024 * 1024) : AutoCloseable {
    private val os = BufferedOutputStream(out, 64 * 1024)
    var written = 0L; private set
    var frames = 0L; private set
    val full: Boolean get() = written >= maxBytes

    init {
        val h = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN)
        h.putInt(0xa1b2c3d4.toInt())   // magic, microsecond timestamps
        h.putShort(2); h.putShort(4)    // version 2.4
        h.putInt(0); h.putInt(0)        // thiszone, sigfigs
        h.putInt(65535)                 // snaplen
        h.putInt(127)                   // LINKTYPE_IEEE802_11_RADIOTAP
        os.write(h.array()); written += 24
    }

    @Synchronized
    fun write(frame: ByteArray, len: Int, freqMhz: Int, rssiDbm: Int?, epochMicros: Long) {
        if (full) return
        // radiotap: version, pad, length(16), present(32) = channel(bit3) + dBm antenna signal(bit5)
        val rtLen = 8 + 4 + (if (rssiDbm != null) 1 else 0)
        val rtPadded = (rtLen + 1) and 1.inv()
        val rec = ByteBuffer.allocate(16 + rtPadded + len).order(ByteOrder.LITTLE_ENDIAN)
        rec.putInt((epochMicros / 1_000_000).toInt())
        rec.putInt((epochMicros % 1_000_000).toInt())
        rec.putInt(rtPadded + len)
        rec.putInt(rtPadded + len)
        rec.put(0); rec.put(0)
        rec.putShort(rtPadded.toShort())
        rec.putInt((1 shl 3) or (if (rssiDbm != null) 1 shl 5 else 0))
        rec.putShort(freqMhz.toShort())
        rec.putShort(if (freqMhz < 3000) 0x00a0 else 0x0140)   // 2 GHz+CCK/OFDM or 5 GHz+OFDM
        if (rssiDbm != null) rec.put(rssiDbm.toByte())
        while (rec.position() < 16 + rtPadded) rec.put(0)
        rec.put(frame, 0, len)
        os.write(rec.array())
        written += rec.capacity()
        frames++
    }

    override fun close() {
        runCatching { os.flush() }
        runCatching { os.close() }
    }
}
