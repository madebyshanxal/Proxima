// SPDX-License-Identifier: GPL-3.0-or-later
package dev.shanxal.proxima.monitor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

class FrameParserTest {
    private fun macBytes(m: String) = m.split(':').map { it.toInt(16).toByte() }.toByteArray()

    private fun mgmt(subtype: Int, a1: String, a2: String, a3: String, fixed: Int, ies: ByteArray): ByteArray {
        val b = ByteArray(24 + fixed + ies.size)
        b[0] = (subtype shl 4).toByte()
        macBytes(a1).copyInto(b, 4); macBytes(a2).copyInto(b, 10); macBytes(a3).copyInto(b, 16)
        ies.copyInto(b, 24 + fixed)
        return b
    }

    private fun ie(id: Int, data: ByteArray) = byteArrayOf(id.toByte(), data.size.toByte()) + data

    @Test fun beaconWithSsidAndChannel() {
        val f = FrameParser.parse(mgmt(8, "ff:ff:ff:ff:ff:ff", "aa:bb:cc:00:11:22", "aa:bb:cc:00:11:22", 12, ie(0, "Hotel".toByteArray()) + ie(3, byteArrayOf(6))))!!
        assertEquals(FrameParser.Kind.BEACON, f.kind)
        assertEquals("aa:bb:cc:00:11:22", f.transmitter)
        assertEquals("Hotel", f.ssid)
        assertEquals(6, f.channel)
    }

    @Test fun hiddenBeaconHasEmptySsid() {
        val f = FrameParser.parse(mgmt(8, "ff:ff:ff:ff:ff:ff", "aa:bb:cc:00:11:22", "aa:bb:cc:00:11:22", 12, ie(0, ByteArray(5))))!!
        assertEquals("", f.ssid)
    }

    @Test fun associationRequestRevealsSsid() {
        val f = FrameParser.parse(mgmt(0, "aa:bb:cc:00:11:22", "02:11:22:33:44:55", "aa:bb:cc:00:11:22", 4, ie(0, "SecretCam".toByteArray())))!!
        assertEquals(FrameParser.Kind.ASSOC_REQUEST, f.kind)
        assertEquals("SecretCam", f.ssid)
        assertEquals("aa:bb:cc:00:11:22", f.receiver)
    }

    @Test fun uplinkDataFrame() {
        val b = ByteArray(100)
        b[0] = 0x88.toByte()        // QoS data
        b[1] = 0x41                 // ToDS + protected
        macBytes("aa:bb:cc:00:11:22").copyInto(b, 4)   // RA = BSSID
        macBytes("10:20:30:40:50:60").copyInto(b, 10)  // TA = station
        macBytes("de:ad:be:ef:00:01").copyInto(b, 16)
        val f = FrameParser.parse(b)!!
        assertEquals(FrameParser.Kind.DATA, f.kind)
        assertEquals(true, f.uplink)
        assertEquals("10:20:30:40:50:60", f.transmitter)
        assertEquals("aa:bb:cc:00:11:22", f.bssid)
        assertTrue(f.protected)
    }

    @Test fun multicastDetection() {
        assertTrue(FrameParser.isMulticast("ff:ff:ff:ff:ff:ff"))
        assertTrue(FrameParser.isMulticast("01:00:5e:00:00:fb"))
        assertFalse(FrameParser.isMulticast("10:20:30:40:50:60"))
    }

    @Test fun shortFramesAreIgnored() {
        assertEquals(null, FrameParser.parse(ByteArray(5)))
    }

    @Test fun pcapHasRadiotapLinkTypeAndRecord() {
        val out = ByteArrayOutputStream()
        PcapWriter(out).use { it.write(ByteArray(30), 30, 2437, -42, 1_000_000L) }
        val b = ByteBuffer.wrap(out.toByteArray()).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(0xa1b2c3d4.toInt(), b.getInt(0))
        assertEquals(127, b.getInt(20))
        val inclLen = b.getInt(24 + 8)
        assertEquals(14 + 30, inclLen)                   // radiotap (13 padded to 14) + frame
        assertEquals(2437, b.getShort(24 + 16 + 8).toInt())
        assertEquals(-42, b.get(24 + 16 + 12).toInt())
    }
}
