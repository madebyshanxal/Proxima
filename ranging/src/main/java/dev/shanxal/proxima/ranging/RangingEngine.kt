// SPDX-License-Identifier: GPL-3.0-or-later
package dev.shanxal.proxima.ranging

import dev.shanxal.proxima.core.Environment
import dev.shanxal.proxima.core.Method
import dev.shanxal.proxima.core.Observation
import dev.shanxal.proxima.core.Radio
import dev.shanxal.proxima.core.Range
import dev.shanxal.proxima.core.RangeContext
import dev.shanxal.proxima.core.RangeEstimator
import dev.shanxal.proxima.core.Receiver
import dev.shanxal.proxima.core.Role
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Combines every distance method into one estimate per device.
 *
 *  1. Wi-Fi RTT and 2. Bluetooth Channel Sounding give direct distances with their own error.
 *  3. Signal strength (RSSI) is turned into distance with the log-distance model
 *     d = 10^((P1m − RSSI) / (10·n)), after a median filter and a small Kalman filter.
 *
 * All estimates are fused in the log-distance domain by inverse variance. A direct measurement's
 * variance grows with its age, so when RTT or Channel Sounding stops, the estimate falls back to RSSI
 * smoothly; and while a direct measurement is fresh, it re-calibrates that device's P1m, so the RSSI
 * estimate carries on from a calibrated state. Not thread-safe: the registry calls it from one thread.
 */
class RangingEngine : RangeEstimator {

    /** Room type (path-loss exponent). */
    @Volatile var environment: Environment = Environment.HOME
    /** One-tap calibrations: key -> measured dBm at 1 m. */
    @Volatile var calibrations: Map<String, Double> = emptyMap()
    /** True while the phone is moving (walking); filters then trust new readings more. */
    @Volatile var moving: Boolean = false

    private val states = HashMap<String, State>()

    private class Precise(val distanceM: Double, val stdM: Double, val method: Method, val timeMs: Long)

    /** One RSSI filter per antenna: the phone and the USB adapter hear differently, so they never mix. */
    private class Filter {
        val window = ArrayDeque<Int>(MEDIAN_WINDOW)
        var x = Double.NaN        // Kalman state: RSSI (dBm)
        var p = 0.0               // Kalman variance
        var lastMs = 0L
        val history = ArrayDeque<Pair<Long, Double>>()  // (time, smoothed rssi) for the trend
    }

    private class State(val radio: Radio, val role: Role) {
        val filters = HashMap<Receiver, Filter>(2)
        var freqMhz: Int? = null
        var txPower: Int? = null
        var learnedP1m = HashMap<Receiver, Double>(2)   // from RTT / Channel Sounding pairs
        var precise: Precise? = null
        var last: Range? = null

        /** The adapter's filter while it is fresh (many readings per second), otherwise the newest one. */
        fun active(now: Long): Pair<Receiver, Filter>? {
            filters[Receiver.DONGLE]?.let { if (!it.x.isNaN() && now - it.lastMs < 3_000) return Receiver.DONGLE to it }
            return filters.entries.filter { !it.value.x.isNaN() }.maxByOrNull { it.value.lastMs }?.let { it.key to it.value }
        }
    }

    override fun update(key: String, obs: Observation, ctx: RangeContext): Range? {
        val s = states.getOrPut(key) { State(ctx.radio, ctx.role) }
        s.freqMhz = ctx.freqMhz ?: s.freqMhz
        s.txPower = ctx.txPowerDbm ?: s.txPower
        val t = obs.timeMs

        val rangeM = obs.rangeM
        val rangeMethod = obs.rangeMethod
        if (rangeM != null && rangeMethod != null && rangeM > 0) {
            s.precise = Precise(rangeM, obs.rangeStdM ?: 1.0, rangeMethod, t)
            // calibrate each antenna's RSSI model while the direct measurement is fresh
            if (rangeM in 0.5..40.0) {
                for ((rx, f) in s.filters) {
                    if (f.x.isNaN() || t - f.lastMs > 3000) continue
                    val p1mEst = f.x + 10 * n() * log10(rangeM)
                    s.learnedP1m[rx] = s.learnedP1m[rx]?.let { 0.85 * it + 0.15 * p1mEst } ?: p1mEst
                }
            }
        }

        val rssi = obs.rssi
        if (rssi != null && rssi in -120..10) {
            val f = s.filters.getOrPut(obs.receiver) { Filter() }
            f.window.addLast(rssi)
            while (f.window.size > MEDIAN_WINDOW) f.window.removeFirst()
            val z = median(f.window)
            val measVar = if (obs.receiver == Receiver.DONGLE) 9.0 else 16.0
            if (f.x.isNaN() || t - f.lastMs > RSSI_MAX_AGE_MS) {
                f.x = z; f.p = measVar; f.history.clear()
            } else {
                val dt = ((t - f.lastMs).coerceAtLeast(0)) / 1000.0
                val q = (if (moving) 6.0 else 0.8) * max(dt, 0.05)
                f.p += q
                val k = f.p / (f.p + measVar)
                f.x += k * (z - f.x)
                f.p *= (1 - k)
            }
            f.lastMs = t
            f.history.addLast(t to f.x)
            while (f.history.isNotEmpty() && t - f.history.first().first > TREND_WINDOW_MS) f.history.removeFirst()
        }
        val r = evaluate(key, s, t)
        s.last = r
        return r
    }

    override fun current(key: String, nowMs: Long): Range? {
        val s = states[key] ?: return null
        val pr = s.precise ?: return s.last
        // only re-evaluate when a direct measurement is ageing out
        if (nowMs - pr.timeMs in 2_000..PRECISE_MAX_AGE_MS + 2_000) {
            s.last = evaluate(key, s, nowMs)
        }
        return s.last
    }

    override fun forget(key: String) { states.remove(key) }
    override fun clear() { states.clear() }

    /** Exposed for the device screen: the 1 m reference in use. */
    fun p1mFor(key: String, nowMs: Long): Double? = states[key]?.let { s -> s.active(nowMs)?.let { p1m(key, s, it.first) } }

    /** The smoothed phone-antenna RSSI right now, for one-tap calibration (stored as the phone's 1 m value). */
    fun phoneRssi(key: String): Double? = states[key]?.filters?.get(Receiver.PHONE)?.x?.takeUnless { it.isNaN() }

    private fun n() = environment.exponent

    private fun p1m(key: String, s: State, rx: Receiver): Double {
        calibrations[key]?.let { return it + if (rx == Receiver.DONGLE) DONGLE_OFFSET_DB else 0.0 }
        s.learnedP1m[rx]?.let { return it }
        val offset = if (rx == Receiver.DONGLE) DONGLE_OFFSET_DB else 0.0
        s.txPower?.let { tx -> if (s.radio == Radio.BLE && tx in -40..20) return tx - 41.0 + offset }
        val f = s.freqMhz
        val base = when (s.radio) {
            Radio.WIFI, Radio.WIFI_DIRECT -> when {
                s.role == Role.CLIENT -> -42.0
                f == null || f < 3000 -> -36.0
                f < 5925 -> -41.0
                else -> -44.0
            }
            Radio.BLE -> -59.0
            Radio.CLASSIC -> -55.0
            Radio.LAN -> -40.0
        }
        return base + offset
    }

    private fun evaluate(key: String, s: State, now: Long): Range? {
        val nn = n()
        val ln10 = ln(10.0)
        var sumW = 0.0
        var sumWX = 0.0
        var method = Method.RSSI
        var haveRssi = false
        val active = s.active(now)

        if (active != null && now - active.second.lastMs < RSSI_MAX_AGE_MS) {
            val (rx, f) = active
            val calibrated = calibrations.containsKey(key) || s.learnedP1m.containsKey(rx)
            val shadow = if (calibrated) 3.5 else 5.5
            val xr = ln10 * (p1m(key, s, rx) - f.x) / (10 * nn)
            val sd = ln10 / (10 * nn) * sqrt(shadow * shadow + f.p)
            val w = 1 / (sd * sd)
            sumW += w; sumWX += w * xr
            haveRssi = true
        }
        val pr = s.precise
        if (pr != null) {
            val age = (now - pr.timeMs) / 1000.0
            if (age * 1000 < PRECISE_MAX_AGE_MS) {
                val d = max(pr.distanceM, 0.1)
                val base = max(pr.stdM, 0.25) / max(d, 0.3) + 0.05
                val drift = WALK_SPEED * age / max(d, 0.5)
                val sd = sqrt(base * base + drift * drift)
                val w = 1 / (sd * sd)
                sumW += w; sumWX += w * ln(d)
                // the direct measurement leads while it carries most of the weight
                if (!haveRssi || w > sumW - w) method = pr.method
            }
        }
        if (sumW == 0.0) return s.last
        val x = sumWX / sumW
        val sd = sqrt(1 / sumW)
        val d = exp(x).coerceIn(0.05, 300.0)
        return Range(
            distanceM = d,
            lowM = exp(x - sd).coerceIn(0.05, 300.0),
            highM = exp(x + sd).coerceIn(0.05, 300.0),
            method = method,
            smoothedRssi = active?.second?.x,
            trendDbPerSec = active?.second?.history?.let { trend(it) } ?: 0.0,
            updatedMs = now,
        )
    }

    companion object {
        const val MEDIAN_WINDOW = 5
        const val TREND_WINDOW_MS = 3_000L
        const val RSSI_MAX_AGE_MS = 30_000L
        const val PRECISE_MAX_AGE_MS = 10_000L
        const val WALK_SPEED = 1.2   // m/s, how fast a stale direct measurement loses trust
        /** The USB adapter's high-gain antennas hear about this much more than the phone (initial guess). */
        const val DONGLE_OFFSET_DB = 6.0

        fun median(values: Collection<Int>): Double {
            val sorted = values.sorted()
            val m = sorted.size / 2
            return if (sorted.size % 2 == 1) sorted[m].toDouble() else (sorted[m - 1] + sorted[m]) / 2.0
        }

        /** Least-squares slope (dB/s) of the smoothed RSSI history. */
        fun trend(h: Collection<Pair<Long, Double>>): Double {
            if (h.size < 3) return 0.0
            val t0 = h.first().first
            var sx = 0.0; var sy = 0.0; var sxx = 0.0; var sxy = 0.0
            for ((t, y) in h) {
                val x = (t - t0) / 1000.0
                sx += x; sy += y; sxx += x * x; sxy += x * y
            }
            val nn = h.size
            val den = nn * sxx - sx * sx
            if (abs(den) < 1e-9) return 0.0
            return ((nn * sxy - sx * sy) / den).coerceIn(-30.0, 30.0)
        }

        /** Distance from RSSI with the log-distance model (for calibration UI and tests). */
        fun distanceFromRssi(rssi: Double, p1m: Double, n: Double): Double = Math.pow(10.0, (p1m - rssi) / (10 * n))

        fun clampDistance(d: Double) = min(max(d, 0.05), 300.0)
    }
}
