// SPDX-License-Identifier: GPL-3.0-or-later
package dev.shanxal.proxima.ui

import android.os.SystemClock
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import dev.shanxal.proxima.core.RoomCheck
import dev.shanxal.proxima.core.RoomCheckStore
import dev.shanxal.proxima.core.Suspicion
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date
import java.util.UUID

private const val CHECK_SECONDS = 60

@Composable
fun RoomCheckScreen(nav: NavController) {
    val g = LocalGraph.current
    val s = rememberSettings()
    val devices by g.registry.devices.collectAsStateWithLifecycle()
    val saved by g.roomChecks.checks.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var phase by rememberSaveable { mutableStateOf(0) }   // 0 idle, 1 running, 2 done
    var progress by remember { mutableStateOf(0f) }
    var startedAt by rememberSaveable { mutableStateOf(0L) }
    var label by rememberSaveable { mutableStateOf("") }
    var savedId by rememberSaveable { mutableStateOf<String?>(null) }
    var expanded by remember { mutableStateOf<String?>(null) }
    val ranked = remember(devices) { devices.sortedByDescending { it.suspicion.score } }
    val flagged = ranked.filter { it.suspicion.level >= Suspicion.Level.MEDIUM }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Column(Modifier.statusBarsPadding().padding(top = 12.dp, start = 4.dp)) {
                Text("Room check", style = MaterialTheme.typography.headlineMedium)
                Text("A guided scan for hidden cameras, bugs and trackers.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        item {
            Panel(color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                when (phase) {
                    0 -> {
                        Text("1. Stand in the middle of the room.\n2. Proxima listens with every radio for $CHECK_SECONDS s (plug the USB adapter in first to also see devices connected to networks).\n3. Devices are ranked by how suspicious they look, with the reasons.", style = MaterialTheme.typography.bodyMedium)
                        Button(onClick = {
                            g.registry.clear()
                            if (!g.controller.scanning.value) g.controller.start()
                            phase = 1; startedAt = System.currentTimeMillis(); savedId = null
                            scope.launch {
                                val t0 = SystemClock.elapsedRealtime()
                                while (phase == 1 && SystemClock.elapsedRealtime() - t0 < CHECK_SECONDS * 1000L) {
                                    progress = (SystemClock.elapsedRealtime() - t0) / (CHECK_SECONDS * 1000f)
                                    delay(250)
                                }
                                if (phase == 1) phase = 2
                            }
                        }, modifier = Modifier.fillMaxWidth().height(52.dp)) { Text("Start room check") }
                    }
                    1 -> {
                        Text("Listening… ${devices.size} devices so far, ${flagged.size} to check", style = MaterialTheme.typography.titleSmall)
                        LinearWavyProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                        TextButton(onClick = { phase = 2 }) { Text("Finish now") }
                    }
                    else -> {
                        Text(
                            if (flagged.isEmpty()) "Nothing stands out among ${devices.size} devices." else "${flagged.size} of ${devices.size} devices are worth checking.",
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Text("Next: the Network check and the Camera check (Tools tab) catch what radio scanning can't.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (savedId == null) {
                            OutlinedTextField(label, { label = it.take(60) }, label = { Text("Name this check (e.g. hotel, room 214)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                FilledTonalButton(onClick = {
                                    val id = UUID.randomUUID().toString()
                                    scope.launch {
                                        g.roomChecks.save(
                                            RoomCheck(id, startedAt, label.ifBlank { "Room check" }, ((System.currentTimeMillis() - startedAt) / 1000).toInt(), RoomCheckStore.snapshot(ranked)),
                                        )
                                        savedId = id
                                    }
                                }) { Text("Save") }
                                TextButton(onClick = { phase = 0 }) { Text("New check") }
                            }
                        } else Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Saved.", style = MaterialTheme.typography.bodyMedium)
                            TextButton(onClick = { phase = 0 }) { Text("New check") }
                        }
                    }
                }
            }
        }
        if (phase >= 1) {
            item { SectionLabel(if (phase == 1) "Most suspicious so far" else "Ranked") }
            items(ranked.take(if (phase == 1) 8 else 60), key = { "r-" + it.key }) { d ->
                Panel(Modifier.animateItem().clickable { nav.navigate("device/${keyArg(d.key)}") }) {
                    DeviceRow(d, s, Modifier.padding(horizontal = 0.dp))
                    d.suspicion.reasons.take(3).forEach { Text("• $it", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
            }
        }
        if (saved.isNotEmpty()) {
            item { Spacer(Modifier.height(4.dp)); SectionLabel("Saved checks") }
            items(saved, key = { "s-" + it.id }) { c ->
                Panel(Modifier.animateItem().clickable { expanded = if (expanded == c.id) null else c.id }) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(c.label, style = MaterialTheme.typography.titleSmall)
                            Text(
                                DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(c.startedAtEpochMs)) +
                                    " · ${c.devices.size} devices · ${c.devices.count { it.score >= 30 }} flagged",
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        IconButton(onClick = { scope.launch { g.roomChecks.delete(c.id) } }) { Icon(Icons.Rounded.Delete, "Delete this check") }
                    }
                    AnimatedVisibility(expanded == c.id) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            c.devices.filter { it.score > 0 }.take(30).forEach { sd ->
                                Text("${sd.title} · ${sd.vendor ?: sd.radio} · score ${sd.score}" + (sd.reasons.firstOrNull()?.let { " · $it" } ?: ""), style = MaterialTheme.typography.bodySmall)
                            }
                            if (c.devices.none { it.score > 0 }) Text("Nothing was flagged.", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        }
    }
}
