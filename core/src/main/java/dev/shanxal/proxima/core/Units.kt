// SPDX-License-Identifier: GPL-3.0-or-later
package dev.shanxal.proxima.core

import java.text.NumberFormat
import java.util.Locale
import kotlin.math.roundToInt

/** Formats distances, signal strength and frequency in the units chosen in Settings. */
object Units {
    private fun nf(digits: Int): NumberFormat = NumberFormat.getNumberInstance(Locale.getDefault()).apply {
        maximumFractionDigits = digits
        minimumFractionDigits = digits
    }

    fun distance(m: Double, s: Settings): String = when (s.distanceUnit) {
        DistanceUnit.METRIC -> if (m < 1.0) "${(m * 100).roundToInt()} cm" else "${nf(if (m < 10) 1 else 0).format(m)} m"
        DistanceUnit.IMPERIAL -> {
            val inches = m / 0.0254
            if (inches < 12) "${inches.roundToInt()} in" else if (inches >= 120) "${(inches / 12).roundToInt()} ft" else {
                val ft = (inches / 12).toInt()
                val inch = (inches - ft * 12).roundToInt()
                if (ft >= 10 || inch == 0) "$ft ft" else if (inch == 12) "${ft + 1} ft" else "$ft ft $inch in"
            }
        }
        DistanceUnit.FEET -> "${nf(if (m < 3) 1 else 0).format(m / 0.3048)} ft"
        DistanceUnit.YARDS -> "${nf(if (m < 9) 1 else 0).format(m / 0.9144)} yd"
        DistanceUnit.PACES -> {
            val p = m / s.paceM
            "${nf(if (p < 10) 1 else 0).format(p)} " + if (p in 0.95..1.05) "pace" else "paces"
        }
    }

    /** A range like "3–6 m" in the chosen unit. */
    fun range(low: Double, high: Double, s: Settings): String {
        val lo = distance(low, s)
        val hi = distance(high, s)
        val unitLo = lo.substringAfterLast(' ')
        val unitHi = hi.substringAfterLast(' ')
        return if (unitLo == unitHi && !lo.contains(" ft ") && !hi.contains(" ft ")) "${lo.substringBeforeLast(' ')}–$hi" else "$lo–$hi"
    }

    /** Signal strength in dBm, or as 0–100 % (−100 dBm = 0 %, −30 dBm = 100 %). */
    fun signal(dbm: Number?, s: Settings): String {
        if (dbm == null) return "—"
        val v = dbm.toDouble()
        return when (s.signalUnit) {
            SignalUnit.DBM -> "${v.roundToInt()} dBm"
            SignalUnit.PERCENT -> "${percent(v)} %"
        }
    }

    fun percent(dbm: Double): Int = (((dbm + 100) / 70.0) * 100).roundToInt().coerceIn(0, 100)

    fun frequency(mhz: Int?, s: Settings): String {
        if (mhz == null) return "—"
        return when (s.frequencyUnit) {
            FrequencyUnit.MHZ -> "$mhz MHz"
            FrequencyUnit.GHZ -> "${nf(3).format(mhz / 1000.0)} GHz"
        }
    }

    fun bytesPerSec(bps: Double): String = when {
        bps >= 1_000_000 -> "${nf(1).format(bps * 8 / 1_000_000)} Mbit/s"
        bps >= 1_000 -> "${nf(0).format(bps * 8 / 1_000)} kbit/s"
        else -> "${(bps * 8).roundToInt()} bit/s"
    }
}

/** Wi-Fi channel and band helpers. */
object WifiBands {
    fun channelOf(freqMhz: Int): Int? = when (freqMhz) {
        2484 -> 14
        in 2412..2472 -> (freqMhz - 2407) / 5
        in 5160..5885 -> (freqMhz - 5000) / 5
        in 5955..7115 -> (freqMhz - 5950) / 5
        else -> null
    }

    fun freqOf(channel: Int, sixGhz: Boolean = false): Int = when {
        sixGhz -> 5950 + channel * 5
        channel == 14 -> 2484
        channel in 1..13 -> 2407 + channel * 5
        else -> 5000 + channel * 5
    }

    fun band(freqMhz: Int?): String = when {
        freqMhz == null -> "?"
        freqMhz < 3000 -> "2.4 GHz"
        freqMhz < 5925 -> "5 GHz"
        else -> "6 GHz"
    }
}
