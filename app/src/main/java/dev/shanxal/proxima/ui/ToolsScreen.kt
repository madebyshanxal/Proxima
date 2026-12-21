// SPDX-License-Identifier: GPL-3.0-or-later
package dev.shanxal.proxima.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.Lan
import androidx.compose.material3.Button
import androidx.compose.material3.ContainedLoadingIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import dev.shanxal.proxima.optics.OpticsAnalyzer
import dev.shanxal.proxima.optics.OpticsCamera
import dev.shanxal.proxima.ui.theme.Signals
import dev.shanxal.proxima.ui.theme.code
import kotlinx.coroutines.launch

@Composable
fun ToolsScreen(nav: NavController) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.statusBarsPadding().padding(top = 12.dp, start = 4.dp)) {
            Text("Tools", style = MaterialTheme.typography.headlineMedium)
            Text("Checks that catch what radio scanning can't.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        ToolCard(Icons.Rounded.Lan, "Network check", "Join the hotel or dorm Wi-Fi first. Proxima asks the network which devices are on it and highlights cameras (ONVIF, video streams).") { nav.navigate("network") }
        ToolCard(Icons.Rounded.CameraAlt, "Camera check", "Finds camera lenses and night-vision lights with your phone's camera: wired and SD-card cameras too, which send no radio signal.") { nav.navigate("camera") }
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun ToolCard(icon: ImageVector, title: String, body: String, onClick: () -> Unit) {
    Panel(Modifier.clickable(onClick = onClick)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Surface(Modifier.size(52.dp), shape = MaterialShapes.Cookie6Sided.toShape(), color = MaterialTheme.colorScheme.primaryContainer) {
                Box(contentAlignment = Alignment.Center) { Icon(icon, null, tint = MaterialTheme.colorScheme.onPrimaryContainer) }
            }
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Text(body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
fun NetworkCheckScreen(nav: NavController) {
    val g = LocalGraph.current
    val p by g.networkCheck.progress.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    Scaffold(topBar = {
        TopAppBar(title = { Text("Network check") }, navigationIcon = { IconButton(onClick = { nav.popBackStack() }) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") } })
    }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).navigationBarsPadding(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Panel {
                Text(
                    "Uses standard discovery only: camera discovery (ONVIF), device announcements (mDNS, SSDP) and one video-stream port check on devices that answered. No other ports are probed.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Button(onClick = { scope.launch { g.networkCheck.run() } }, enabled = !p.running, modifier = Modifier.fillMaxWidth().height(52.dp)) {
                    Text(if (p.running) "Checking…" else "Check this network")
                }
                if (p.running) Row(verticalAlignment = Alignment.CenterVertically) {
                    ContainedLoadingIndicator(Modifier.size(40.dp)); Spacer(Modifier.width(12.dp)); Text(p.step)
                }
                p.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                p.network?.let { Text("Network: $it", style = MaterialTheme.typography.bodySmall) }
            }
            if (!p.running && p.step == "Done") {
                if (p.isolated) Banner("Nothing else answered", "This network probably keeps guests apart (client isolation). Radio scanning and the camera check still work.", null, {})
                val cams = p.hosts.filter { "onvif" in it.tags || "rtsp" in it.tags || "upnp-camera" in it.tags }
                Panel {
                    SectionLabel("${p.hosts.size} devices answered" + if (cams.isNotEmpty()) " · ${cams.size} camera-like" else "")
                    p.hosts.forEach { h ->
                        val camera = h in cams
                        Column(Modifier.padding(vertical = 4.dp)) {
                            Text(
                                (h.name ?: h.ip) + if (camera) "  ·  camera-like" else "",
                                style = MaterialTheme.typography.titleSmall, color = if (camera) Signals.High else MaterialTheme.colorScheme.onSurface,
                            )
                            Text(listOfNotNull(h.ip, h.mac, h.maker, h.model).joinToString(" · "), style = MaterialTheme.typography.code, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            if (h.services.isNotEmpty()) Text(h.services.take(4).joinToString(", "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                Text("These devices also appear on the Nearby tab under \"Direct & network\".", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
fun CameraCheckScreen(nav: NavController) {
    val context = LocalContext.current
    var granted by remember { mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it }
    var mode by remember { mutableStateOf(OpticsAnalyzer.Mode.INFRARED) }
    var front by remember { mutableStateOf(true) }
    var count by remember { mutableIntStateOf(0) }
    var brightness by remember { mutableIntStateOf(0) }
    Scaffold(topBar = {
        TopAppBar(title = { Text("Camera check") }, navigationIcon = { IconButton(onClick = { nav.popBackStack() }) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") } })
    }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).navigationBarsPadding(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                SegmentedButton(mode == OpticsAnalyzer.Mode.INFRARED, { mode = OpticsAnalyzer.Mode.INFRARED; front = true }, SegmentedButtonDefaults.itemShape(0, 2)) { Text("Infrared lights") }
                SegmentedButton(mode == OpticsAnalyzer.Mode.GLINT, { mode = OpticsAnalyzer.Mode.GLINT; front = false }, SegmentedButtonDefaults.itemShape(1, 2)) { Text("Lens glint") }
            }
            Text(
                if (mode == OpticsAnalyzer.Mode.INFRARED)
                    "Switch the lights off. Night-vision cameras light the room with infrared you can't see, but phone cameras can (front cameras often see it best). Slowly sweep the room; bright points are circled."
                else "The flashlight is on. A camera lens throws it straight back as a small, sharp sparkle. Hold the phone at eye level and sweep slowly; a sparkle that stays in place is circled.",
                style = MaterialTheme.typography.bodyMedium,
            )
            if (!granted) {
                Button(onClick = { launcher.launch(Manifest.permission.CAMERA) }, modifier = Modifier.fillMaxWidth()) { Text("Allow the camera") }
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Front camera", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    Switch(front, { front = it })
                }
                OpticsCamera(
                    mode = mode, torch = mode == OpticsAnalyzer.Mode.GLINT && !front, front = front, highlight = Signals.High,
                    modifier = Modifier.fillMaxWidth(),
                ) { n, b -> count = n; brightness = b }
                Text(
                    when {
                        mode == OpticsAnalyzer.Mode.INFRARED && brightness > 70 -> "The room is too bright: switch the lights off for this check."
                        count == 0 -> "Nothing circled right now."
                        else -> "$count spot(s) circled: look closely at them. Bulbs, standby LEDs and shiny screws can look similar."
                    },
                    style = MaterialTheme.typography.titleSmall,
                )
            }
        }
    }
}
