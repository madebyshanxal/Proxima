// SPDX-License-Identifier: GPL-3.0-or-later
package dev.shanxal.proxima.ranging

import dev.shanxal.proxima.core.Environment
import dev.shanxal.proxima.core.Method
import dev.shanxal.proxima.core.Observation
import dev.shanxal.proxima.core.Radio
import dev.shanxal.proxima.core.RangeContext
import dev.shanxal.proxima.core.Receiver
import dev.shanxal.proxima.core.Role
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class RangingEngineTest {
    private val ctx = RangeContext(Radio.BLE, Role.ADVERTISER, 2440, null)

    private fun rssi(t: Long, v: Int, rx: Receiver = Receiver.PHONE) = Observation("k", Radio.BLE, Role.ADVERTISER, t, rssi = v, receiver = rx)

    @Test fun rssiAtReferenceIsAboutOneMetre() {
        val e = RangingEngine().apply { environment = Environment.HOME }
        var r = e.update("k", rssi(0, -59), ctx)
        for (i in 1..10) r = e.update("k", rssi(i * 100L, -59), ctx)
        assertNotNull(r)
        assertEquals(1.0, r!!.distanceM, 0.05)
        assertEquals(Method.RSSI, r.method)
        assertTrue(r.lowM < 1.0 && r.highM > 1.0)
    }

    @Test fun weakerSignalIsFarther() {
        val e = RangingEngine()
        for (i in 0..10) e.update("k", rssi(i * 100L, -59), ctx)
        val near = e.current("k", 1000)!!.distanceM
        val e2 = RangingEngine()
        for (i in 0..10) e2.update("k", rssi(i * 100L, -80), ctx)
        val far = e2.current("k", 1000)!!.distanceM
        assertTrue("far $far near $near", far > near * 4)
    }

    @Test fun freshRttLeadsAndStaleRttFallsBack() {
        val e = RangingEngine()
        for (i in 0..10) e.update("k", rssi(i * 100L, -80), ctx)   // RSSI alone says ~6 m
        val r = e.update("k", Observation("k", Radio.BLE, Role.ADVERTISER, 1100, rangeM = 2.0, rangeStdM = 0.3, rangeMethod = Method.RTT), ctx)!!
        assertEquals(Method.RTT, r.method)
        assertTrue("fused ${r.distanceM}", abs(r.distanceM - 2.0) < 0.6)
        // 20 s later with only RSSI the estimate is RSSI-based again
        val later = e.update("k", rssi(21_100, -80), ctx)!!
        assertEquals(Method.RSSI, later.method)
    }

    @Test fun rttCalibratesTheRssiModel() {
        val e = RangingEngine()
        for (i in 0..20) e.update("k", rssi(i * 100L, -70), ctx)
        repeat(20) { i ->
            e.update("k", rssi(2100L + i * 100, -70), ctx)
            e.update("k", Observation("k", Radio.BLE, Role.ADVERTISER, 2100L + i * 100, rangeM = 1.5, rangeStdM = 0.3, rangeMethod = Method.RTT), ctx)
        }
        // RTT stops; RSSI unchanged: the estimate should stay near the calibrated 1.5 m, not jump to the uncalibrated ~2.3 m
        val r = e.update("k", rssi(30_000, -70), ctx)!!
        assertEquals(Method.RSSI, r.method)
        assertTrue("calibrated ${r.distanceM}", abs(r.distanceM - 1.5) < 0.35)
    }

    @Test fun adapterAndPhoneFiltersDontMix() {
        val e = RangingEngine()
        for (i in 0..10) {
            e.update("k", rssi(i * 100L, -60, Receiver.PHONE), ctx)
            e.update("k", rssi(i * 100L, -54, Receiver.DONGLE), ctx)   // adapter hears ~6 dB more
        }
        val r = e.current("k", 1100)!!
        assertEquals(-54.0, r.smoothedRssi!!, 1.0)
        assertTrue(abs(r.distanceM - 1.1) < 0.3)
    }

    @Test fun trendIsPositiveWhenSignalRises() {
        val h = (0..10).map { (it * 300L) to (-80.0 + it) }
        assertTrue(RangingEngine.trend(h) > 2.5)
        assertEquals(Homing.Trend.WARMER, Homing.trend(RangingEngine.trend(h)))
    }

    @Test fun directionSweepFindsThePeak() {
        val s = DirectionSweep()
        for (deg in 0 until 360 step 5) {
            val diff = minOf(abs(deg - 90), 360 - abs(deg - 90))
            s.add(deg.toFloat(), -60.0 - diff / 10.0)
        }
        val r = s.result()!!
        assertTrue("bearing ${r.bearingDeg}", abs(r.bearingDeg - 95f) < 20f)
        assertTrue(r.confident)
    }

    @Test fun proximityScale() {
        assertEquals(1.0, Homing.proximity(0.2), 1e-9)
        assertEquals(0.0, Homing.proximity(50.0), 1e-9)
        assertTrue(Homing.beepIntervalMs(1.0) < Homing.beepIntervalMs(0.0))
    }
}
