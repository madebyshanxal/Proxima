// SPDX-License-Identifier: GPL-3.0-or-later
package dev.shanxal.proxima.ui

import android.media.AudioManager
import android.media.ToneGenerator
import android.os.VibrationEffect
import android.os.VibratorManager
import androidx.compose.animation.core.animateFloatAsState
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Navigation
import androidx.compose.material.icons.rounded.TrendingDown
import androidx.compose.material.icons.rounded.TrendingFlat
import androidx.compose.material.icons.rounded.TrendingUp
import androidx.compose.material3.CircularWavyProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import dev.shanxal.proxima.core.Units
import dev.shanxal.proxima.ranging.DirectionSweep
import dev.shanxal.proxima.ranging.Homing
import dev.shanxal.proxima.ui.theme.Signals
import dev.shanxal.proxima.ui.theme.bigNumber
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

@Composable
fun HomingScreen(nav: NavController, key: String) {
    val g = LocalGraph.current
    val s = rememberSettings()
    val context = LocalContext.current
    val devices by g.registry.devices.collectAsStateWithLifecycle()
    val d = devices.firstOrNull { it.key == key }
    val scanning by g.controller.scanning.collectAsStateWithLifecycle()
    val heading by g.sensors.heading.collectAsStateWithLifecycle()
    var sound by remember { mutableStateOf(s.sound) }
    var haptics by remember { mutableStateOf(s.haptics) }
    val history = remember(key) { mutableStateListOf<Double>() }

    // focus every source on this device while the screen is open
    DisposableEffect(key, d != null) {
        if (d != null) g.controller.focus(d)
        g.sensors.start()
        onDispose { g.controller.focus(null); g.sensors.stop() }
    }
    LaunchedEffect(Unit) { if (!scanning) g.controller.start() }

    val range = d?.range
    val proximity = range?.let { Homing.proximity(it.distanceM) } ?: 0.0
    val animated by animateFloatAsState(proximity.toFloat(), label = "proximity")
    LaunchedEffect(range?.updatedMs) { range?.smoothedRssi?.let { history += it; if (history.size > 90) history.removeAt(0) } }

    // beeps and pulses that speed up as you get closer
    val prox by rememberUpdatedState(proximity)
    val hasRange by rememberUpdatedState(range != null)
    val soundOn by rememberUpdatedState(sound)
    val hapticsOn by rememberUpdatedState(haptics)
    val tone = remember { runCatching { ToneGenerator(AudioManager.STREAM_MUSIC, 70) }.getOrNull() }
    DisposableEffect(tone) { onDispose { tone?.release() } }
    LaunchedEffect(Unit) {
        val vibrator = context.getSystemService(VibratorManager::class.java)?.defaultVibrator
        while (isActive) {
            if (hasRange) {
                if (soundOn) tone?.startTone(ToneGenerator.TONE_PROP_BEEP, 60)
                if (hapticsOn) vibrator?.vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK))
            }
            delay(if (hasRange) Homing.beepIntervalMs(prox) else 500)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(d?.title?.let { "Homing: $it" } ?: "Homing", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { IconButton(onClick = { nav.popBackStack() }) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") } },
            )
        },
    ) { pad ->
        Column(
            Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).navigationBarsPadding(),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Box(Modifier.size(280.dp), contentAlignment = Alignment.Center) {
                CircularWavyProgressIndicator(progress = { animated }, modifier = Modifier.size(280.dp))
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
                    Text(range?.let { Units.distance(it.distanceM, s).tight() } ?: "—", style = MaterialTheme.typography.bigNumber)
                    range?.let {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            MethodChip(it.method)
                            Text(distanceDetail(d, s)?.substringAfter(' ').orEmpty(), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
            range?.let { TrendLine(it.trendDbPerSec) }
            if (d == null) Text("Waiting for this device…", style = MaterialTheme.typography.bodyMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ToggleButton(checked = sound, onCheckedChange = { sound = it }) { Text("Sound") }
                ToggleButton(checked = haptics, onCheckedChange = { haptics = it }) { Text("Vibration") }
            }
            if (history.size > 2) Panel { SectionLabel("Signal"); Sparkline(history.toList()) }
            SweepPanel(heading, g.sensors.hasCompass) { range?.smoothedRssi }
            Panel {
                SectionLabel("Tips")
                Text("Walk slowly and watch the trend. Hold the phone the same way the whole time.", style = MaterialTheme.typography.bodyMedium)
                Text("Signal strength jumps around indoors, so trust the trend over a few steps, not a single number.", style = MaterialTheme.typography.bodyMedium)
                if (d?.radio == dev.shanxal.proxima.core.Radio.WIFI) Text(
                    "For Wi-Fi devices, the USB adapter (if plugged in) now stays on this device's channel for the fastest readings.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
private fun TrendLine(dbPerSec: Double) {
    val t = Homing.trend(dbPerSec)
    val (icon, text, color) = when (t) {
        Homing.Trend.WARMER -> Triple(Icons.Rounded.TrendingUp, "Warmer: you're getting closer", Signals.Good)
        Homing.Trend.COLDER -> Triple(Icons.Rounded.TrendingDown, "Colder: you're moving away", Signals.High)
        Homing.Trend.STEADY -> Triple(Icons.Rounded.TrendingFlat, "Steady", MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = color)
        Spacer(Modifier.width(8.dp))
        Text(text, style = MaterialTheme.typography.titleSmall, color = color)
    }
}

/** Direction sweep: turn slowly once; the body blocks the signal from behind, so the strongest heading points at it. */
@Composable
private fun SweepPanel(heading: Float?, hasCompass: Boolean, rssi: () -> Double?) {
    val sweep = remember { DirectionSweep() }
    var running by remember { mutableStateOf(false) }
    var coverage by remember { mutableStateOf(0) }
    var result by remember { mutableStateOf<DirectionSweep.Result?>(null) }
    val scope = rememberCoroutineScope()
    val currentHeading by rememberUpdatedState(heading)
    val currentRssi by rememberUpdatedState(rssi)
    Panel {
        SectionLabel("Direction")
        if (!hasCompass) { Text("This phone has no compass sensor.", style = MaterialTheme.typography.bodyMedium); return@Panel }
        when {
            running -> {
                Text("Hold the phone in front of you and turn slowly on the spot, one full circle (about 20 s).", style = MaterialTheme.typography.bodyMedium)
                LinearWavyProgressIndicator(progress = { coverage / 360f }, modifier = Modifier.fillMaxWidth())
                OutlinedButton(onClick = { running = false; result = sweep.result() }) { Text("Done") }
            }
            result != null -> {
                val r = result ?: return@Panel
                val relative = currentHeading?.let { r.bearingDeg - it } ?: 0f
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Navigation, null, Modifier.size(64.dp).rotate(relative), tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(14.dp))
                    Column {
                        Text(if (r.confident) "Most likely this way" else "Rough direction", style = MaterialTheme.typography.titleSmall)
                        Text(
                            if (r.confident) "The arrow follows as you turn. Signal spread ${r.spreadDb.toInt()} dB."
                            else "The signal barely changed while turning (${r.spreadDb.toInt()} dB). Try again in a quieter spot, or move a few steps first.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                OutlinedButton(onClick = { result = null }) { Text("Sweep again") }
            }
            else -> {
                Text("Turn once on the spot and Proxima points to where the signal is strongest.", style = MaterialTheme.typography.bodyMedium)
                FilledTonalButton(onClick = {
                    sweep.clear(); coverage = 0; running = true
                    scope.launch {
                        val t0 = System.currentTimeMillis()
                        while (running && System.currentTimeMillis() - t0 < 40_000) {
                            val h = currentHeading; val v = currentRssi()
                            if (h != null && v != null) sweep.add(h, v)
                            coverage = sweep.coverageDeg().coerceAtMost(360)
                            if (coverage >= 360) break
                            delay(100)
                        }
                        if (running) { running = false; result = sweep.result() }
                    }
                }) { Text("Find direction") }
            }
        }
    }
}
