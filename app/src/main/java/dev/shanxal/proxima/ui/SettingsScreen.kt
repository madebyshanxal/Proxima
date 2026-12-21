// SPDX-License-Identifier: GPL-3.0-or-later
package dev.shanxal.proxima.ui

import android.content.Intent
import androidx.core.net.toUri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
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
import dev.shanxal.proxima.BuildConfig
import dev.shanxal.proxima.core.DistanceUnit
import dev.shanxal.proxima.core.Environment
import dev.shanxal.proxima.core.FrequencyUnit
import dev.shanxal.proxima.core.Settings
import dev.shanxal.proxima.core.SignalUnit
import dev.shanxal.proxima.core.ThemeMode
import dev.shanxal.proxima.core.Units
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(nav: NavController) {
    val g = LocalGraph.current
    val s = rememberSettings()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snack = remember { SnackbarHostState() }
    val devices by g.registry.devices.collectAsStateWithLifecycle()
    var whatsNew by remember { mutableStateOf<String?>(null) }
    fun set(t: (Settings) -> Settings) { scope.launch { g.settings.update(t) } }

    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri != null) scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching { context.contentResolver.openOutputStream(uri)?.bufferedWriter()?.use { w -> CsvExport.write(w, devices, s) } }.isSuccess
            }
            snack.showSnackbar(if (ok) "Exported ${devices.size} devices." else "Export failed.")
        }
    }

    Scaffold(
        topBar = { TopAppBar(title = { Text("Settings") }, navigationIcon = { IconButton(onClick = { nav.popBackStack() }) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") } }) },
        snackbarHost = { SnackbarHost(snack) },
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).navigationBarsPadding(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Panel {
                SectionLabel("Units")
                Text("Distance", style = MaterialTheme.typography.titleSmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        DistanceUnit.METRIC to "Metric (cm/m)", DistanceUnit.IMPERIAL to "Imperial (ft/in)", DistanceUnit.FEET to "Feet",
                        DistanceUnit.YARDS to "Yards", DistanceUnit.PACES to "Paces",
                    ).forEach { (u, label) -> FilterChip(s.distanceUnit == u, { set { it.copy(distanceUnit = u) } }, { Text(label) }) }
                }
                Text("Example: 3.4 m shows as ${Units.distance(3.4, s)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (s.distanceUnit == DistanceUnit.PACES) {
                    Text("Your pace: ${Units.distance(s.paceM, s.copy(distanceUnit = DistanceUnit.METRIC))}", style = MaterialTheme.typography.bodyMedium)
                    Slider(s.paceM.toFloat(), { v -> set { it.copy(paceM = (v * 100).toInt() / 100.0) } }, valueRange = 0.4f..1.2f)
                }
                Text("Signal strength", style = MaterialTheme.typography.titleSmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(s.signalUnit == SignalUnit.DBM, { set { it.copy(signalUnit = SignalUnit.DBM) } }, { Text("dBm") })
                    FilterChip(s.signalUnit == SignalUnit.PERCENT, { set { it.copy(signalUnit = SignalUnit.PERCENT) } }, { Text("Percent") })
                }
                Text("Frequency", style = MaterialTheme.typography.titleSmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(s.frequencyUnit == FrequencyUnit.MHZ, { set { it.copy(frequencyUnit = FrequencyUnit.MHZ) } }, { Text("MHz") })
                    FilterChip(s.frequencyUnit == FrequencyUnit.GHZ, { set { it.copy(frequencyUnit = FrequencyUnit.GHZ) } }, { Text("GHz") })
                }
            }
            Panel {
                SectionLabel("Distance")
                Text("Room type (how fast signals fade)", style = MaterialTheme.typography.titleSmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(Environment.OPEN to "Open space", Environment.HOME to "Home / hotel room", Environment.OFFICE to "Office / many walls")
                        .forEach { (e, label) -> FilterChip(s.environment == e, { set { it.copy(environment = e) } }, { Text(label) }) }
                }
                Text("${s.calibrations.size} device(s) calibrated with \"I'm 1 m away\".", style = MaterialTheme.typography.bodySmall)
                if (s.calibrations.isNotEmpty()) TextButton(onClick = { set { it.copy(calibrations = emptyMap()) } }) { Text("Clear all calibrations") }
            }
            Panel {
                SectionLabel("Scanning and homing")
                ToggleRow("Classic Bluetooth discovery (pauses BLE for 12 s every 30 s)", s.classicScan) { v -> set { it.copy(classicScan = v) }; g.controller.setClassic(v) }
                ToggleRow("Homing sound", s.sound) { v -> set { it.copy(sound = v) } }
                ToggleRow("Homing vibration", s.haptics) { v -> set { it.copy(haptics = v) } }
            }
            Panel {
                SectionLabel("Appearance")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(ThemeMode.SYSTEM to "System", ThemeMode.DARK to "Dark", ThemeMode.LIGHT to "Light")
                        .forEach { (m, label) -> FilterChip(s.theme == m, { set { it.copy(theme = m) } }, { Text(label) }) }
                }
                ToggleRow("Wallpaper colours (Material You)", s.dynamicColor) { v -> set { it.copy(dynamicColor = v) } }
            }
            Panel {
                SectionLabel("Data")
                Text("Everything stays on this phone. Exports are saved where you choose.", style = MaterialTheme.typography.bodySmall)
                OutlinedButton(onClick = { export.launch("proxima-devices-${System.currentTimeMillis() / 1000}.csv") }, enabled = devices.isNotEmpty()) {
                    Text("Export current devices (CSV)")
                }
            }
            Panel {
                SectionLabel("About")
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Proxima", style = MaterialTheme.typography.titleLarge)
                    VersionBadge()
                }
                Text("Version ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) · built ${BuildConfig.BUILD_DATE}", style = MaterialTheme.typography.bodySmall)
                Text(
                    "Free software under the GNU GPL v3.0 or later. The USB adapter's capture helper is a separate program under GPL-2.0 (OpenIPC devourer driver, libusb LGPL-2.1).",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    "Also uses: AndroidX and Jetpack Compose (Apache-2.0), Shizuku API (Apache-2.0), Cal Sans, Outfit and OpenMono fonts (SIL OFL 1.1), " +
                        "Wireshark's maker database (GPL-2.0+) and the Bluetooth SIG company identifiers.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, BuildConfig.SOURCE_URL.toUri())) } }) { Text("Source code") }
                    TextButton(onClick = {
                        scope.launch {
                            whatsNew = withContext(Dispatchers.IO) { runCatching { context.assets.open("whats_new.md").bufferedReader().readText() }.getOrNull() }
                                ?.ifBlank { null } ?: "No notes for this version."
                        }
                    }) { Text("What's new") }
                }
                whatsNew?.let { Text(it.replace("**", ""), style = MaterialTheme.typography.bodySmall) }
                Spacer(Modifier.height(6.dp))
                MadeByShanxal(Modifier.align(Alignment.CenterHorizontally))
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
private fun ToggleRow(label: String, value: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f).padding(end = 12.dp), style = MaterialTheme.typography.bodyMedium)
        Switch(value, onChange)
    }
}
