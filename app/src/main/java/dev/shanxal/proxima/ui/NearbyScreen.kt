// SPDX-License-Identifier: GPL-3.0-or-later
package dev.shanxal.proxima.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Usb
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import android.content.Intent
import android.provider.Settings as AndroidSettings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import dev.shanxal.proxima.core.SystemState
import kotlinx.coroutines.delay
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import dev.shanxal.proxima.core.Device
import dev.shanxal.proxima.core.Radio
import dev.shanxal.proxima.core.Role
import dev.shanxal.proxima.core.SourceStatus
import dev.shanxal.proxima.core.Suspicion

enum class DeviceFilter(val label: String, val test: (Device) -> Boolean) {
    ALL("All", { true }),
    NETWORKS("Wi-Fi networks", { it.radio == Radio.WIFI && it.role == Role.ACCESS_POINT }),
    CLIENTS("Wi-Fi devices", { it.radio == Radio.WIFI && it.role == Role.CLIENT }),
    BLUETOOTH("Bluetooth", { it.radio == Radio.BLE || it.radio == Radio.CLASSIC }),
    HIDDEN("Hidden", { it.hidden }),
    SUSPICIOUS("Suspicious", { it.suspicion.level >= Suspicion.Level.MEDIUM }),
    OTHER("Direct & network", { it.radio == Radio.WIFI_DIRECT || it.radio == Radio.LAN }),
}

@Composable
fun NearbyScreen(nav: NavController) {
    val g = LocalGraph.current
    val s = rememberSettings()
    val devices by g.registry.devices.collectAsStateWithLifecycle()
    val scanning by g.controller.scanning.collectAsStateWithLifecycle()
    val wifiStatus by g.wifi.status.collectAsStateWithLifecycle()
    val adapter by g.monitor.adapter.collectAsStateWithLifecycle()
    val monitorStatus by g.monitor.status.collectAsStateWithLifecycle()
    var filter by rememberSaveable { mutableStateOf(DeviceFilter.ALL) }
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current
    var locationOn by remember { mutableStateOf(true) }
    // re-check whenever the screen comes back (e.g. from Location settings), and every few seconds while open
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) { locationOn = SystemState.locationOn(context); delay(3_000) }
        }
    }
    val shown = remember(devices, filter) { devices.filter(filter.test) }

    Box(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 96.dp)) {
            item {
                Row(Modifier.statusBarsPadding().padding(start = 20.dp, end = 8.dp, top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Nearby", style = MaterialTheme.typography.headlineMedium)
                        Text(
                            if (scanning) "${devices.size} devices · nearest first" else "Not scanning",
                            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (scanning) LoadingIndicator(Modifier.size(36.dp))
                    IconButton(onClick = { nav.navigate("settings") }) { Icon(Icons.Rounded.Settings, "Settings") }
                }
            }
            if (!locationOn) item {
                Banner(
                    "Location is off",
                    "Android gives apps no Wi-Fi or Bluetooth scan results while Location is switched off. Proxima doesn't use your position.",
                    "Turn on", { context.startActivity(Intent(AndroidSettings.ACTION_LOCATION_SOURCE_SETTINGS)) },
                )
            }
            if (locationOn && scanning && wifiStatus.state == SourceStatus.State.LIMITED) item {
                Banner(
                    "Wi-Fi scans are limited to 4 every 2 minutes",
                    "Turn off Developer options › Wi-Fi scan throttling, or use Shizuku, for scans every few seconds.",
                    "How", { nav.navigate("sources") },
                )
            }
            if (adapter != null && monitorStatus.state != SourceStatus.State.RUNNING && scanning) item {
                Banner(
                    "USB adapter plugged in",
                    if (monitorStatus.state == SourceStatus.State.NEEDS_PERMISSION) "Allow Proxima to use it to see devices connected to networks."
                    else monitorStatus.detail.ifBlank { "Start it on the Sources tab." },
                    "Open", { nav.navigate("sources") }, icon = true,
                )
            }
            item {
                LazyRow(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(DeviceFilter.entries) { f ->
                        val n = if (f == DeviceFilter.ALL) devices.size else devices.count(f.test)
                        FilterChip(selected = filter == f, onClick = { filter = f }, label = { Text("${f.label} · $n") })
                    }
                }
            }
            if (shown.isEmpty()) item {
                EmptyState(
                    if (scanning) "Listening…" else "Start a scan",
                    if (scanning) "Devices appear here as they're heard, nearest first." else "Proxima scans Wi-Fi and Bluetooth around you and estimates how far away each device is.",
                )
            }
            items(shown, key = { it.key }) { d ->
                Column(Modifier.animateItem()) {
                    DeviceRow(d, s, Modifier.clickable { nav.navigate("device/${keyArg(d.key)}") })
                    HorizontalDivider(Modifier.padding(start = 74.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                }
            }
        }
        ExtendedFloatingActionButton(
            onClick = { if (scanning) g.controller.stop() else g.controller.start() },
            icon = { Icon(if (scanning) Icons.Rounded.Stop else Icons.Rounded.PlayArrow, null) },
            text = { Text(if (scanning) "Stop" else "Start scanning") },
            modifier = Modifier.align(Alignment.BottomEnd).padding(20.dp),
            containerColor = if (scanning) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.primaryContainer,
        )
    }
}

@Composable
fun Banner(title: String, body: String, action: String?, onAction: () -> Unit, icon: Boolean = false) {
    Panel(Modifier.padding(horizontal = 16.dp, vertical = 6.dp), color = MaterialTheme.colorScheme.tertiaryContainer) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (icon) { Icon(Icons.Rounded.Usb, null, tint = MaterialTheme.colorScheme.onTertiaryContainer); Spacer(Modifier.width(10.dp)) }
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onTertiaryContainer)
                Spacer(Modifier.height(2.dp))
                Text(body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onTertiaryContainer)
            }
            if (action != null) TextButton(onClick = onAction) { Text(action) }
        }
    }
}
