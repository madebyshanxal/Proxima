// SPDX-License-Identifier: GPL-3.0-or-later
package dev.shanxal.proxima.ui

import android.content.Intent
import android.provider.Settings as AndroidSettings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import dev.shanxal.proxima.core.SourceStatus
import dev.shanxal.proxima.radio.ChannelSounding
import dev.shanxal.proxima.shizuku.ShizukuBridge
import dev.shanxal.proxima.ui.theme.Signals
import dev.shanxal.proxima.ui.theme.code
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@Composable
fun SourcesScreen(nav: NavController) {
    val g = LocalGraph.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val wifi by g.wifi.status.collectAsStateWithLifecycle()
    val ble by g.ble.status.collectAsStateWithLifecycle()
    val classic by g.classic.status.collectAsStateWithLifecycle()
    val direct by g.wifiDirect.status.collectAsStateWithLifecycle()
    val monitor by g.monitor.status.collectAsStateWithLifecycle()
    val adapter by g.monitor.adapter.collectAsStateWithLifecycle()
    val stats by g.monitor.stats.collectAsStateWithLifecycle()
    val useAdapter by g.controller.useAdapter.collectAsStateWithLifecycle()
    val cs by g.channelSounding.availability.collectAsStateWithLifecycle()
    val shizuku by g.shizuku.state.collectAsStateWithLifecycle()
    val autoUnthrottle by g.controller.autoUnthrottle.collectAsStateWithLifecycle()
    val scanning by g.controller.scanning.collectAsStateWithLifecycle()
    var log by remember { mutableStateOf<String?>(null) }
    var wifiStatusText by remember { mutableStateOf<String?>(null) }

    val capture = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/vnd.tcpdump.pcap")) { uri ->
        if (uri != null) context.contentResolver.openOutputStream(uri)?.let { g.monitor.startCapture(it) }
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.statusBarsPadding().padding(top = 12.dp, start = 4.dp)) {
            Text("Sources", style = MaterialTheme.typography.headlineMedium)
            Text("Every radio Proxima listens with, and how it's doing.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        Panel {
            SourceLine("Phone Wi-Fi", wifi)
            Text(
                if (g.wifi.throttled) "Android's scan limit is ON: 4 scans every 2 minutes. Turn off Developer options › Wi-Fi scan throttling (or use Shizuku below) for a scan every few seconds."
                else "Android's scan limit is off: scans run every few seconds.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (g.wifi.throttled) TextButton(onClick = {
                runCatching { context.startActivity(Intent(AndroidSettings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)) }
            }) { Text("Open Developer options") }
            Text(
                if (g.wifi.rttSupported) "Wi-Fi RTT: supported on this phone (used with routers that support it)." else "Wi-Fi RTT: not supported on this phone.",
                style = MaterialTheme.typography.bodySmall,
            )
        }
        Panel {
            SourceLine("Bluetooth LE", ble)
            SourceLine("Classic Bluetooth", classic)
            SourceLine("Wi-Fi Direct", direct)
            Text(
                "Channel Sounding: " + when (cs) {
                    ChannelSounding.Availability.AVAILABLE -> "available (with paired devices that support it)"
                    ChannelSounding.Availability.DISABLED -> "turned off on this phone"
                    ChannelSounding.Availability.UNSUPPORTED_ANDROID -> "needs Android 16"
                    ChannelSounding.Availability.CHECKING -> "checking…"
                    ChannelSounding.Availability.NOT_SUPPORTED -> "not supported on this phone"
                },
                style = MaterialTheme.typography.bodySmall,
            )
        }

        Panel {
            SectionLabel("USB Wi-Fi adapter (monitor mode)")
            SourceLine(adapter?.name ?: "USB adapter", monitor)
            adapter?.let { Text("USB ID ${it.vidPid}", style = MaterialTheme.typography.code, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            if (adapter == null) Text(
                "Plugged in but nothing shows? On OnePlus, OPPO and realme phones, turn on Settings › Additional settings › OTG connection " +
                    "first (it switches itself off after 10 minutes unused), then unplug and replug the adapter.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary,
            )
            Text(
                "With an RTL8812BU / RTL8822BU adapter (such as the TP-Link Archer T3U Plus) on a USB-C OTG adapter, Proxima sees devices connected to networks, " +
                    "reveals hidden network names and reads signals hundreds of times a second. Receive only: nothing is ever transmitted.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Use the adapter when scanning", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                Switch(useAdapter, { g.controller.setAdapter(it) })
            }
            if (adapter != null && adapter?.permitted == false) FilledTonalButton(onClick = { g.monitor.requestPermission() }) { Text("Allow Proxima to use it") }
            if (monitor.state == SourceStatus.State.RUNNING) {
                Text(
                    "Channel ${stats.channel}${if (stats.locked) " (held for homing)" else " (hopping)"} · ${stats.framesPerSec} frames/s · ${stats.totalFrames} total" +
                        if (stats.dropped > 0) " · ${stats.dropped} dropped" else "",
                    style = MaterialTheme.typography.code,
                )
                if (stats.capturing) {
                    Text("Recording .pcap: ${stats.captureBytes / 1024} KB (stops at 200 MB)", style = MaterialTheme.typography.bodySmall)
                    OutlinedButton(onClick = { g.monitor.stopCapture() }) { Text("Stop recording") }
                } else FilledTonalButton(onClick = { capture.launch("proxima-capture-${System.currentTimeMillis() / 1000}.pcap") }) { Text("Record to .pcap (Wireshark)") }
            } else if (adapter != null && adapter?.permitted == true && !scanning) {
                Text("Starts with the next scan.", style = MaterialTheme.typography.bodySmall)
            }
            TextButton(onClick = {
                scope.launch {
                    log = withContext(Dispatchers.IO) {
                        listOf("monitor.log" to 25, "capture-helper.log" to 40).joinToString("\n\n") { (name, n) ->
                            "— $name —\n" + (File(context.cacheDir, name).takeIf { it.isFile && it.length() > 0 }?.readLines()?.takeLast(n)?.joinToString("\n") ?: "(empty)")
                        }
                    }
                }
            }) { Text("Show adapter logs") }
            log?.let { Text(it, style = MaterialTheme.typography.code, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }

        Panel {
            SectionLabel("Shizuku (optional)")
            Text(
                when (shizuku) {
                    ShizukuBridge.State.NOT_INSTALLED -> "Not installed. Proxima works fully without it."
                    ShizukuBridge.State.NOT_RUNNING -> "Installed but not running: start it in the Shizuku app."
                    ShizukuBridge.State.NEEDS_PERMISSION -> "Running. Allow Proxima to use it."
                    ShizukuBridge.State.DENIED -> "Proxima was refused. Allow it in the Shizuku app."
                    ShizukuBridge.State.READY -> "Ready."
                },
                style = MaterialTheme.typography.bodyMedium,
            )
            if (shizuku == ShizukuBridge.State.NEEDS_PERMISSION) FilledTonalButton(onClick = { g.shizuku.requestPermission() }) { Text("Allow Proxima") }
            if (shizuku == ShizukuBridge.State.READY) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Switch the Wi-Fi scan limit off while scanning (restored when you stop)", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    Switch(autoUnthrottle, { g.controller.autoUnthrottle.value = it })
                }
                TextButton(onClick = { scope.launch { wifiStatusText = g.shizuku.wifiStatus() ?: "Couldn't read it." } }) { Text("Show Wi-Fi status") }
                wifiStatusText?.let { Text(it.take(4000), style = MaterialTheme.typography.code, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
        }
        Spacer(Modifier.height(20.dp))
    }
}

@Composable
private fun SourceLine(name: String, status: SourceStatus) {
    val (color, word) = when (status.state) {
        SourceStatus.State.RUNNING -> Signals.Good to "On"
        SourceStatus.State.STARTING -> MaterialTheme.colorScheme.primary to "Starting"
        SourceStatus.State.LIMITED -> Signals.Medium to "Limited"
        SourceStatus.State.OFF -> MaterialTheme.colorScheme.outline to "Off"
        SourceStatus.State.UNAVAILABLE -> MaterialTheme.colorScheme.outline to "Unavailable"
        SourceStatus.State.NEEDS_PERMISSION -> Signals.Medium to "Needs permission"
        SourceStatus.State.ERROR -> Signals.High to "Problem"
    }
    Row(verticalAlignment = Alignment.Top) {
        Box(Modifier.padding(top = 7.dp).size(9.dp).background(color, CircleShape))
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text("$name · $word", style = MaterialTheme.typography.titleSmall)
            if (status.detail.isNotBlank()) Text(status.detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

