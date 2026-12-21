// SPDX-License-Identifier: GPL-3.0-or-later
package dev.shanxal.proxima.ui

import android.os.SystemClock
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.MyLocation
import androidx.compose.material.icons.rounded.Straighten
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import dev.shanxal.proxima.core.Device
import dev.shanxal.proxima.core.DevicePatch
import dev.shanxal.proxima.core.Observation
import dev.shanxal.proxima.core.Radio
import dev.shanxal.proxima.core.Receiver
import dev.shanxal.proxima.core.Role
import dev.shanxal.proxima.core.Settings
import dev.shanxal.proxima.core.SourceStatus
import dev.shanxal.proxima.core.Units
import dev.shanxal.proxima.core.WifiBands
import dev.shanxal.proxima.radio.ChannelSounding
import dev.shanxal.proxima.ranging.Homing
import dev.shanxal.proxima.ui.theme.bigNumber
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs

@Composable
fun DeviceScreen(nav: NavController, key: String) {
    val g = LocalGraph.current
    val s = rememberSettings()
    val devices by g.registry.devices.collectAsStateWithLifecycle()
    val d = devices.firstOrNull { it.key == key }
    val snack = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val rssiHistory = remember(key) { mutableStateListOf<Double>() }
    LaunchedEffect(key) {
        g.registry.observations.collect { o ->
            val r = o.rssi
            if (o.key == key && r != null) { rssiHistory += r.toDouble(); if (rssiHistory.size > 120) rssiHistory.removeAt(0) }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(d?.title ?: "Device", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { IconButton(onClick = { nav.popBackStack() }) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") } },
            )
        },
        snackbarHost = { SnackbarHost(snack) },
    ) { pad ->
        if (d == null) {
            EmptyState("Not heard recently", "This device hasn't been heard for a while, or scanning stopped.", Modifier.padding(pad))
            return@Scaffold
        }
        Column(
            Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            DistanceHero(d, s)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(onClick = { nav.navigate("homing/${keyArg(d.key)}") }, modifier = Modifier.weight(1f).height(52.dp), enabled = d.radio != Radio.LAN && d.radio != Radio.WIFI_DIRECT) {
                    Icon(Icons.Rounded.MyLocation, null); Spacer(Modifier.width(8.dp)); Text("Home in")
                }
                FilledTonalButton(
                    onClick = {
                        val rssi = g.engine.phoneRssi(d.key)
                        if (rssi == null) scope.launch { snack.showSnackbar("Needs a fresh reading from the phone's own radio first.") }
                        else scope.launch {
                            g.settings.update { it.copy(calibrations = it.calibrations + (d.key to rssi)) }
                            snack.showSnackbar("Calibrated: ${Units.signal(rssi, s)} at 1 m for this device.")
                        }
                    },
                    modifier = Modifier.weight(1f).height(52.dp), enabled = d.radio != Radio.LAN && d.radio != Radio.WIFI_DIRECT,
                ) { Icon(Icons.Rounded.Straighten, null); Spacer(Modifier.width(8.dp)); Text("I'm 1 m away") }
            }
            if (s.calibrations.containsKey(d.key)) {
                OutlinedButton(onClick = { scope.launch { g.settings.update { it.copy(calibrations = it.calibrations - d.key) } } }, modifier = Modifier.fillMaxWidth()) {
                    Text("Remove this device's calibration")
                }
            }
            ChannelSoundingPanel(d)
            if (d.radio == Radio.WIFI && d.role == Role.CLIENT) TrafficTestPanel(d)
            if (rssiHistory.size > 2) Panel {
                SectionLabel("Signal")
                Sparkline(rssiHistory.toList())
                Text(
                    "Last ${rssiHistory.size} readings · now ${Units.signal(rssiHistory.last(), s)}" + (d.range?.let { " · " + trendText(it.trendDbPerSec) } ?: ""),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (d.suspicion.reasons.isNotEmpty()) Panel {
                SectionLabel("Why it's flagged")
                d.suspicion.reasons.forEach { Text("• $it", style = MaterialTheme.typography.bodyMedium) }
                Text("A ranking aid, not proof. Check the place it points to.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            DetailsPanel(d, s)
            Spacer(Modifier.height(16.dp))
        }
    }
}

fun trendText(dbPerSec: Double) = when (Homing.trend(dbPerSec)) {
    Homing.Trend.WARMER -> "getting closer"
    Homing.Trend.COLDER -> "moving away"
    Homing.Trend.STEADY -> "steady"
}

@Composable
private fun DistanceHero(d: Device, s: Settings) {
    Panel(color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            DeviceGlyph(d, 52.dp)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(radioLabel(d), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                Text(d.vendor ?: "Unknown maker", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            SuspicionChip(d.suspicion)
        }
        val r = d.range
        Text(r?.let { Units.distance(it.distanceM, s).tight() } ?: "—", style = MaterialTheme.typography.bigNumber)
        if (r != null) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MethodChip(r.method)
                Text(distanceDetail(d, s).orEmpty().substringAfter(' '), style = MaterialTheme.typography.bodyMedium)
            }
            Text(methodExplanation(r.method), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else Text(
            if (d.radio == Radio.LAN) "Found on the network you've joined: network discovery can't tell where it is."
            else if (d.radio == Radio.WIFI_DIRECT) "Android gives no signal strength for Wi-Fi Direct devices."
            else "Waiting for a signal reading…",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

fun methodExplanation(m: dev.shanxal.proxima.core.Method) = when (m) {
    dev.shanxal.proxima.core.Method.RTT -> "Wi-Fi RTT: timed round trips to this router, about 1–2 m accurate."
    dev.shanxal.proxima.core.Method.CHANNEL_SOUNDING -> "Bluetooth Channel Sounding: sub-metre accuracy."
    dev.shanxal.proxima.core.Method.RSSI -> "From signal strength: walls and bodies change it, so the range is wide. Homing mode finds it best."
}

@Composable
private fun ChannelSoundingPanel(d: Device) {
    val g = LocalGraph.current
    if (d.radio != Radio.BLE || !d.bonded) return
    val avail by g.channelSounding.availability.collectAsStateWithLifecycle()
    val active by g.channelSounding.active.collectAsStateWithLifecycle()
    val msg by g.channelSounding.message.collectAsStateWithLifecycle()
    if (avail != ChannelSounding.Availability.AVAILABLE) return
    Panel {
        SectionLabel("Precise ranging")
        Text("This paired device may support Bluetooth Channel Sounding (sub-metre distance). Keep Proxima open while it runs.", style = MaterialTheme.typography.bodyMedium)
        if (active == d.key) OutlinedButton(onClick = { g.channelSounding.stop() }) { Text("Stop Channel Sounding") }
        else FilledTonalButton(onClick = { d.address?.let { g.channelSounding.start(d.key, it) } }) { Text("Start Channel Sounding") }
        msg?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

/**
 * Traffic test: a streaming camera uploads steadily, and its bitrate changes when its picture changes.
 * Three 10 s phases — normal, changed (cover / lights off), normal again — compare this device's upload.
 */
@Composable
private fun TrafficTestPanel(d: Device) {
    val g = LocalGraph.current
    val monitorStatus by g.monitor.status.collectAsStateWithLifecycle()
    var phase by remember { mutableStateOf(-1) }       // -1 idle, 0..2 running, 3 done
    var progress by remember { mutableStateOf(0f) }
    var result by remember { mutableStateOf<String?>(null) }
    val samples = remember { Array(3) { mutableListOf<Double>() } }
    val latest = rememberUpdated(d.upRate)
    val scope = rememberCoroutineScope()

    Panel {
        SectionLabel("Traffic test")
        if (monitorStatus.state != SourceStatus.State.RUNNING) {
            Text("Needs the USB adapter in monitor mode (Sources tab).", style = MaterialTheme.typography.bodyMedium)
            return@Panel
        }
        Text("Upload now: ${Units.bytesPerSec(d.upRate)}", style = MaterialTheme.typography.bodyMedium)
        val steps = listOf(
            "Leave the room as it is…",
            "Now cover the spot you suspect, or switch the lights off, and wave a hand in front of it…",
            "Put everything back as it was…",
        )
        when (phase) {
            -1 -> {
                Text("A camera's upload changes when what it sees changes. The test takes 30 seconds in three steps.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                FilledTonalButton(onClick = {
                    samples.forEach { it.clear() }; result = null
                    scope.launch {
                        for (p in 0..2) {
                            phase = p
                            val t0 = SystemClock.elapsedRealtime()
                            while (SystemClock.elapsedRealtime() - t0 < 10_000) {
                                progress = (SystemClock.elapsedRealtime() - t0) / 10_000f
                                samples[p] += latest.value
                                delay(500)
                            }
                        }
                        phase = 3
                        val base = (samples[0].average() + samples[2].average()) / 2
                        val changed = samples[1].average()
                        val ratio = abs(changed - base) / maxOf(base, 1.0)
                        val matches = base > 5_000 && ratio > 0.4
                        result = if (matches) "Its upload changed by ${(ratio * 100).toInt()} % with the scene: this behaves like a camera looking at that spot."
                        else if (base <= 5_000) "It barely uploads (${Units.bytesPerSec(base)}): unlikely to be streaming video right now."
                        else "Its upload didn't follow the change (${(ratio * 100).toInt()} %): probably not watching that spot."
                        if (matches) g.registry.ingest(
                            Observation(d.key, Radio.WIFI, Role.CLIENT, SystemClock.elapsedRealtime(), receiver = Receiver.DONGLE, patch = DevicePatch(tags = setOf("motion-test"))),
                        )
                    }
                }) { Text("Start the 30 s test") }
            }
            in 0..2 -> {
                Text("Step ${phase + 1} of 3: ${steps[phase]}", style = MaterialTheme.typography.titleSmall)
                LinearWavyProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
            }
            else -> {
                Text(result.orEmpty(), style = MaterialTheme.typography.bodyMedium)
                OutlinedButton(onClick = { phase = -1 }) { Text("Run again") }
            }
        }
    }
}

@Composable
private fun <T> rememberUpdated(value: T): androidx.compose.runtime.State<T> {
    val state = remember { mutableStateOf(value) }
    state.value = value
    return state
}

@Composable
private fun DetailsPanel(d: Device, s: Settings) {
    Panel {
        SectionLabel("Details")
        InfoRow("Network name", d.ssid ?: if (d.hidden) "Hidden" + if (d.extra["revealed"] == "yes") " (revealed)" else "" else null)
        InfoRow("Name", d.name)
        InfoRow("Address", d.address, mono = true)
        InfoRow("Maker", d.vendor)
        InfoRow("Model / type", d.model)
        InfoRow("Channel", d.channel?.let { "$it (${WifiBands.band(d.freqMhz)})" })
        InfoRow("Frequency", d.freqMhz?.takeIf { d.radio == Radio.WIFI }?.let { Units.frequency(it, s) })
        InfoRow("Width", d.widthMhz?.let { "$it MHz" })
        InfoRow("Standard", d.standard)
        InfoRow("Security", d.security)
        InfoRow("Connected to", d.associatedTo, mono = true)
        InfoRow("Looking for", d.probedSsids.takeIf { it.isNotEmpty() }?.joinToString(", "))
        InfoRow("Upload", d.upRate.takeIf { it > 0 }?.let { Units.bytesPerSec(it) })
        InfoRow("Download", d.downRate.takeIf { it > 0 }?.let { Units.bytesPerSec(it) })
        InfoRow("Signal", d.lastRssi?.let { Units.signal(it, s) + if (d.lastReceiver == Receiver.DONGLE) " (adapter)" else " (phone)" })
        InfoRow("Transmit power", d.txPowerDbm?.let { "$it dBm" })
        InfoRow("Wi-Fi RTT", if (d.rttCapable) "Supported" else null)
        InfoRow("Paired", if (d.bonded) "Yes" else null)
        InfoRow("Services", d.services.takeIf { it.isNotEmpty() }?.joinToString(", "))
        InfoRow("Labels", d.tags.takeIf { it.isNotEmpty() }?.joinToString(", "))
        d.extra.filterKeys { it != "revealed" }.forEach { (k, v) -> InfoRow(k, v) }
        InfoRow("Heard", "${d.sightings} times")
    }
}
