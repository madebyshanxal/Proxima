// SPDX-License-Identifier: GPL-3.0-or-later
package dev.shanxal.proxima.core

import android.content.Context
import android.location.LocationManager

/** System switches that scanning depends on. */
object SystemState {
    /** Android delivers no Wi-Fi or Bluetooth scan results while Location is switched off. */
    fun locationOn(context: Context): Boolean =
        context.getSystemService(LocationManager::class.java)?.isLocationEnabled ?: true
}
