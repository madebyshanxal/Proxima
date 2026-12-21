// SPDX-License-Identifier: GPL-3.0-or-later
package dev.shanxal.proxima.core

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.io.File

/** Saved room checks, one JSON file each in the app's private storage. */
class RoomCheckStore(context: Context) {
    private val dir = File(context.filesDir, "room-checks").apply { mkdirs() }
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }
    private val _checks = MutableStateFlow<List<RoomCheck>>(emptyList())
    val checks: StateFlow<List<RoomCheck>> = _checks.asStateFlow()

    suspend fun load() = withContext(Dispatchers.IO) {
        _checks.value = dir.listFiles { f -> f.extension == "json" }.orEmpty()
            .mapNotNull { f -> runCatching { json.decodeFromString<RoomCheck>(f.readText()) }.getOrNull() }
            .sortedByDescending { it.startedAtEpochMs }
    }

    suspend fun save(check: RoomCheck) = withContext(Dispatchers.IO) {
        require(check.id.all { it.isLetterOrDigit() || it == '-' }) { "bad id" }
        val tmp = File(dir, "${check.id}.json.tmp")
        tmp.writeText(json.encodeToString(check))
        tmp.renameTo(File(dir, "${check.id}.json"))
        load()
    }

    suspend fun delete(id: String) = withContext(Dispatchers.IO) {
        if (id.all { it.isLetterOrDigit() || it == '-' }) File(dir, "$id.json").delete()
        load()
    }

    companion object {
        fun snapshot(devices: List<Device>): List<SavedDevice> = devices.map { d ->
            SavedDevice(
                key = d.key, radio = d.radio.name, role = d.role.name, title = d.title, vendor = d.vendor,
                address = d.address, distanceM = d.range?.distanceM, method = d.range?.method?.name,
                rssi = d.lastRssi, score = d.suspicion.score, reasons = d.suspicion.reasons,
            )
        }
    }
}
