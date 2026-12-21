// SPDX-License-Identifier: GPL-3.0-or-later
package dev.shanxal.proxima.ui

import dev.shanxal.proxima.core.Device
import dev.shanxal.proxima.core.Settings
import dev.shanxal.proxima.core.Units
import java.io.Writer

/** Writes devices as CSV (RFC 4180 quoting), with distances in the chosen unit. */
object CsvExport {
    private fun q(v: Any?): String {
        val s = v?.toString() ?: ""
        // neutralise spreadsheet formulas (CSV injection) and quote everything
        val safe = if (s.startsWith("=") || s.startsWith("+") || s.startsWith("-") && s.toDoubleOrNull() == null || s.startsWith("@")) "'$s" else s
        return "\"" + safe.replace("\"", "\"\"") + "\""
    }

    fun write(w: Writer, devices: List<Device>, s: Settings) {
        w.write(listOf("title", "radio", "role", "address", "maker", "model", "network", "hidden", "channel", "signal_dbm", "distance", "method", "range", "score", "reasons").joinToString(",") { q(it) })
        w.write("\r\n")
        for (d in devices) {
            w.write(
                listOf(
                    d.title, d.radio.name, d.role.name, d.address, d.vendor, d.model, d.ssid, d.hidden, d.channel, d.lastRssi,
                    d.range?.let { Units.distance(it.distanceM, s) }, d.range?.method?.name,
                    d.range?.let { Units.range(it.lowM, it.highM, s) }, d.suspicion.score, d.suspicion.reasons.joinToString("; "),
                ).joinToString(",") { q(it) },
            )
            w.write("\r\n")
        }
    }
}
