// SPDX-License-Identifier: GPL-3.0-or-later
package dev.shanxal.proxima.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.Locale

class UnitsAndScoringTest {
    @Before fun locale() { Locale.setDefault(Locale.US) }

    private val metric = Settings()

    @Test fun metricDistances() {
        assertEquals("45 cm", Units.distance(0.45, metric))
        assertEquals("3.4 m", Units.distance(3.42, metric))
        assertEquals("12 m", Units.distance(12.4, metric))
    }

    @Test fun imperialAndOthers() {
        assertEquals("6 in", Units.distance(0.1524, metric.copy(distanceUnit = DistanceUnit.IMPERIAL)))
        assertEquals("3 ft 3 in", Units.distance(1.0, metric.copy(distanceUnit = DistanceUnit.IMPERIAL)))
        assertEquals("33 ft", Units.distance(10.0, metric.copy(distanceUnit = DistanceUnit.IMPERIAL)))
        assertEquals("1.1 yd", Units.distance(1.0, metric.copy(distanceUnit = DistanceUnit.YARDS)))
        assertEquals("4.0 paces", Units.distance(3.0, metric.copy(distanceUnit = DistanceUnit.PACES)))
    }

    @Test fun rangeSharesTheUnit() {
        assertEquals("2.0–4.5 m", Units.range(2.0, 4.5, metric))
    }

    @Test fun signalAndFrequency() {
        assertEquals("-65 dBm", Units.signal(-65, metric))
        assertEquals("50 %", Units.signal(-65, metric.copy(signalUnit = SignalUnit.PERCENT)))
        assertEquals("5.180 GHz", Units.frequency(5180, metric.copy(frequencyUnit = FrequencyUnit.GHZ)))
    }

    @Test fun channels() {
        assertEquals(6, WifiBands.channelOf(2437))
        assertEquals(36, WifiBands.channelOf(5180))
        assertEquals(1, WifiBands.channelOf(5955))
        assertEquals(2437, WifiBands.freqOf(6))
        assertEquals(5180, WifiBands.freqOf(36))
    }

    @Test fun randomisedMacsHaveNoMaker() {
        assertTrue(Vendors.isRandomized("da:a1:19:00:00:01"))
        assertTrue(!Vendors.isRandomized("00:bc:99:00:00:01"))
    }

    private fun device(vendor: String? = null, name: String? = null, tags: Set<String> = emptySet(), role: Role = Role.ACCESS_POINT, up: Double = 0.0) = Device(
        key = "k", radio = Radio.WIFI, role = role, firstSeenMs = 0, lastSeenMs = 0, sightings = 1, name = name, hidden = false,
        ssid = null, address = null, vendor = vendor, model = null, channel = null, freqMhz = null, widthMhz = null, standard = null,
        security = null, rttCapable = false, csCapable = false, bonded = false, associatedTo = null, probedSsids = emptySet(),
        services = emptySet(), tags = tags, extra = emptyMap(), group = null, lastRssi = null, lastReceiver = Receiver.PHONE,
        txPowerDbm = null, bytesUp = 0, bytesDown = 0, upRate = up, downRate = 0.0, range = null, suspicion = Suspicion(0, emptyList()),
    )

    @Test fun cameraSignalsScoreHigh() {
        val s = DefaultScorer()
        val cam = s.score(device(vendor = "Hangzhou Hikvision", tags = setOf("onvif")), emptyMap(), 0)
        assertEquals(Suspicion.Level.HIGH, cam.level)
        assertEquals(2, cam.reasons.size)
        val plain = s.score(device(vendor = "Apple"), emptyMap(), 0)
        assertEquals(Suspicion.Level.NONE, plain.level)
        val streaming = s.score(device(role = Role.CLIENT, up = 200_000.0), emptyMap(), 0)
        assertTrue(streaming.score >= 30)
        val named = s.score(device(name = "HD-CAM_8822"), emptyMap(), 0)
        assertTrue(named.score >= 30)
    }
}
