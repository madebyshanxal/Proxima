// SPDX-License-Identifier: GPL-3.0-or-later
package dev.shanxal.proxima.ranging

import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** Warmer / colder feedback for homing mode. */
object Homing {
    enum class Trend { WARMER, STEADY, COLDER }

    fun trend(dbPerSec: Double): Trend = when {
        dbPerSec > 0.8 -> Trend.WARMER
        dbPerSec < -0.8 -> Trend.COLDER
        else -> Trend.STEADY
    }

    /** 0 (far, ≥ 30 m) … 1 (touching, ≤ 0.3 m), logarithmic so close range has the most resolution. */
    fun proximity(distanceM: Double): Double {
        val lo = ln(0.3); val hi = ln(30.0)
        return (1 - (ln(distanceM.coerceIn(0.3, 30.0)) - lo) / (hi - lo)).coerceIn(0.0, 1.0)
    }

    /** Time between beeps: 1.6 s far away down to 0.08 s right next to it. */
    fun beepIntervalMs(proximity: Double): Long = (1600 * (0.05).pow(proximity)).roundToInt().toLong().coerceAtLeast(80)
}

/**
 * Direction sweep: the user turns slowly in place while the phone reads its heading and the target's
 * signal. The body blocks the signal from behind, so the strongest direction points at the device.
 * The bearing is the power-weighted circular mean of the headings, using only readings in the top part
 * of the observed range.
 */
class DirectionSweep {
    private val samples = ArrayList<Pair<Float, Double>>()   // heading (deg), rssi (dBm)

    fun add(headingDeg: Float, rssi: Double) {
        samples += ((headingDeg % 360 + 360) % 360) to rssi
    }

    fun clear() = samples.clear()

    /** Degrees of the circle covered so far (in 10° bins). */
    fun coverageDeg(): Int = samples.map { (it.first / 10).toInt() }.toSet().size * 10

    data class Result(val bearingDeg: Float, val spreadDb: Double, val confident: Boolean)

    fun result(): Result? {
        if (samples.size < 8) return null
        // average per 10° bin first so slow and fast parts of the turn weigh the same
        val bins = samples.groupBy { (it.first / 10).toInt() }.mapValues { (_, v) -> v.map { it.second }.average() }
        val max = bins.values.max(); val min = bins.values.min()
        val spread = max - min
        val floor = max - spread * 0.4
        var sx = 0.0; var sy = 0.0
        for ((bin, rssi) in bins) {
            if (rssi < floor) continue
            val w = 10.0.pow((rssi - max) / 10)      // linear power relative to the peak
            val a = Math.toRadians(bin * 10.0 + 5)
            sx += w * cos(a); sy += w * sin(a)
        }
        val bearing = ((Math.toDegrees(atan2(sy, sx)) + 360) % 360).toFloat()
        val concentration = sqrt(sx * sx + sy * sy)
        return Result(bearing, spread, confident = spread >= 6 && coverageDeg() >= 300 && concentration > 0)
    }
}
