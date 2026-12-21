// SPDX-License-Identifier: GPL-3.0-or-later
package dev.shanxal.proxima.core

import android.content.Context
import java.util.zip.GZIPInputStream

/**
 * Offline maker lookup.
 *  - MAC address prefixes: the IEEE registry as published in Wireshark's `manuf` file (assets/oui.dat, gzip,
 *    24-, 28- and 36-bit blocks).
 *  - Bluetooth company identifiers: the Bluetooth SIG assigned numbers (assets/bt_company.dat, gzip).
 * Loaded lazily on a background thread the first time it is needed.
 */
class Vendors(private val context: Context) {
    private val oui24 = HashMap<Int, String>(40_000)
    private val ouiLong = HashMap<String, String>(25_000)
    private val bt = HashMap<Int, String>(5_000)
    @Volatile private var loaded = false

    private fun ensureLoaded() {
        if (loaded) return
        synchronized(this) {
            if (loaded) return
            runCatching {
                GZIPInputStream(context.assets.open("oui.dat")).bufferedReader().useLines { lines ->
                    lines.forEach { line ->
                        val tab = line.indexOf('\t')
                        if (tab <= 0) return@forEach
                        val hex = line.substring(0, tab)
                        val name = line.substring(tab + 1)
                        if (hex.length == 6) hex.toIntOrNull(16)?.let { oui24[it] = name } else ouiLong[hex] = name
                    }
                }
            }
            runCatching {
                GZIPInputStream(context.assets.open("bt_company.dat")).bufferedReader().useLines { lines ->
                    lines.forEach { line ->
                        val tab = line.indexOf('\t')
                        if (tab > 0) line.substring(0, tab).toIntOrNull(16)?.let { bt[it] = line.substring(tab + 1) }
                    }
                }
            }
            loaded = true
        }
    }

    /** Loads both tables now (call off the main thread at start-up). */
    fun preload() = ensureLoaded()

    /** Maker for a MAC address, or null when unknown or when the address is randomised (locally administered). */
    fun forMac(mac: String?): String? {
        if (mac == null) return null
        val hex = mac.filter { it.isLetterOrDigit() }.uppercase()
        if (hex.length < 6) return null
        if (isRandomized(mac)) return null
        ensureLoaded()
        if (hex.length >= 9) ouiLong[hex.substring(0, 9)]?.let { return it }
        if (hex.length >= 7) ouiLong[hex.substring(0, 7)]?.let { return it }
        return hex.substring(0, 6).toIntOrNull(16)?.let { oui24[it] }
    }

    /** Maker for a Bluetooth company identifier (from BLE manufacturer data). */
    fun forCompany(id: Int): String? {
        ensureLoaded()
        return bt[id]
    }

    companion object {
        /** True for locally administered (randomised / private) addresses: bit 1 of the first octet. */
        fun isRandomized(mac: String): Boolean {
            val first = mac.take(2).toIntOrNull(16) ?: return false
            return first and 0x02 != 0
        }
    }
}
