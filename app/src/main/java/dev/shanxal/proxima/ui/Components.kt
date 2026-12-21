// SPDX-License-Identifier: GPL-3.0-or-later
package dev.shanxal.proxima.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.Lan
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.Router
import androidx.compose.material.icons.rounded.Sensors
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.shanxal.proxima.AppGraph
import dev.shanxal.proxima.BuildConfig
import dev.shanxal.proxima.R
import dev.shanxal.proxima.core.Device
import dev.shanxal.proxima.core.Method
import dev.shanxal.proxima.core.Radio
import dev.shanxal.proxima.core.Role
import dev.shanxal.proxima.core.Settings
import dev.shanxal.proxima.core.Suspicion
import dev.shanxal.proxima.core.Units
import dev.shanxal.proxima.ui.theme.Signals
import dev.shanxal.proxima.ui.theme.eyebrow
import dev.shanxal.proxima.ui.theme.number
import dev.shanxal.proxima.ui.theme.smallNumber

val LocalGraph = staticCompositionLocalOf<AppGraph> { error("no graph") }

fun radioIcon(d: Device): ImageVector = when (d.radio) {
    Radio.WIFI -> if (d.role == Role.CLIENT) Icons.Rounded.PhoneAndroid else Icons.Rounded.Router
    Radio.BLE, Radio.CLASSIC -> Icons.Rounded.Bluetooth
    Radio.WIFI_DIRECT -> Icons.Rounded.Cast
    Radio.LAN -> Icons.Rounded.Lan
}

fun radioLabel(d: Device): String = when (d.radio) {
    Radio.WIFI -> if (d.role == Role.CLIENT) "Wi-Fi device" else "Wi-Fi network"
    Radio.BLE -> "Bluetooth LE"
    Radio.CLASSIC -> "Bluetooth"
    Radio.WIFI_DIRECT -> "Wi-Fi Direct"
    Radio.LAN -> "On your network"
}

/** OpenMono's space is a full cell wide; a thin space keeps "14 cm" together on screen. */
fun String.tight(): String = replace(' ', '\u2009')

fun methodLabel(m: Method) = when (m) {
    Method.RTT -> "RTT"
    Method.CHANNEL_SOUNDING -> "CS"
    Method.RSSI -> "RSSI"
}

/** "RTT ±1.2 m" or "RSSI 3–6 m". */
fun distanceDetail(d: Device, s: Settings): String? {
    val r = d.range ?: return null
    return if (r.method == Method.RSSI) "${methodLabel(r.method)} ${Units.range(r.lowM, r.highM, s)}"
    else "${methodLabel(r.method)} ±${Units.distance(((r.highM - r.lowM) / 2).coerceAtLeast(0.1), s)}"
}

@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(text.uppercase(), style = MaterialTheme.typography.eyebrow, color = MaterialTheme.colorScheme.primary, modifier = modifier)
}

@Composable
fun Panel(modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.surfaceContainer, content: @Composable ColumnScope.() -> Unit) {
    Surface(modifier.fillMaxWidth(), shape = RoundedCornerShape(24.dp), color = color) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp), content = content)
    }
}

@Composable
fun InfoRow(label: String, value: String?, mono: Boolean = false) {
    if (value.isNullOrBlank()) return
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.widthIn(min = 110.dp, max = 140.dp))
        Text(value, style = if (mono) MaterialTheme.typography.smallNumber else MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
    }
}

@Composable
fun DeviceGlyph(d: Device, size: Dp = 44.dp) {
    val level = d.suspicion.level
    val bg by animateColorAsState(
        if (level >= Suspicion.Level.MEDIUM) Signals.forLevel(level).copy(alpha = 0.22f) else MaterialTheme.colorScheme.secondaryContainer,
        label = "glyph",
    )
    Surface(Modifier.size(size), shape = MaterialShapes.Cookie7Sided.toShape(), color = bg, contentColor = MaterialTheme.colorScheme.onSecondaryContainer) {
        Box(contentAlignment = Alignment.Center) { Icon(radioIcon(d), null, Modifier.size(size * 0.5f)) }
    }
}

@Composable
fun SuspicionChip(s: Suspicion) {
    if (s.level == Suspicion.Level.NONE) return
    val c = Signals.forLevel(s.level)
    val text = when (s.level) {
        Suspicion.Level.HIGH -> "Suspicious"
        Suspicion.Level.MEDIUM -> "Check"
        else -> "Low"
    }
    Row(
        Modifier.background(c.copy(alpha = 0.16f), RoundedCornerShape(50)).padding(horizontal = 8.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(7.dp).background(c, CircleShape))
        Spacer(Modifier.width(5.dp))
        Text(text, style = MaterialTheme.typography.labelSmall, color = c)
    }
}

@Composable
fun MethodChip(m: Method) {
    val c = when (m) {
        Method.RTT, Method.CHANNEL_SOUNDING -> MaterialTheme.colorScheme.primary
        Method.RSSI -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Text(
        methodLabel(m), style = MaterialTheme.typography.labelSmall, color = c,
        modifier = Modifier.background(c.copy(alpha = 0.12f), RoundedCornerShape(6.dp)).padding(horizontal = 6.dp, vertical = 2.dp),
    )
}

@Composable
fun DeviceRow(d: Device, s: Settings, modifier: Modifier = Modifier) {
    val distance = d.range?.let { Units.distance(it.distanceM, s) }
    Row(
        modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)
            .semantics(mergeDescendants = true) {
                contentDescription = "${d.title}, ${radioLabel(d)}" + (distance?.let { ", about $it away" } ?: "")
            },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        DeviceGlyph(d)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(d.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                Spacer(Modifier.width(6.dp))
                SuspicionChip(d.suspicion)
            }
            val sub = listOfNotNull(
                radioLabel(d),
                d.vendor,
                d.channel?.let { "ch $it" },
                d.lastRssi?.let { Units.signal(it, s) },
            ).joinToString(" · ")
            Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(10.dp))
        Column(horizontalAlignment = Alignment.End) {
            Text(distance?.tight() ?: "—", style = MaterialTheme.typography.number)
            d.range?.let { MethodChip(it.method) }
        }
    }
}

/** A small line graph of recent values. */
@Composable
fun Sparkline(values: List<Double>, modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.primary, min: Double? = null, max: Double? = null) {
    Canvas(modifier.fillMaxWidth().height(72.dp)) {
        if (values.size < 2) return@Canvas
        val lo = min ?: values.min()
        val hi = (max ?: values.max()).let { if (it - lo < 1) lo + 1 else it }
        val path = Path()
        values.forEachIndexed { i, v ->
            val x = i / (values.size - 1f) * size.width
            val y = size.height - ((v - lo) / (hi - lo)).toFloat().coerceIn(0f, 1f) * size.height
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawPath(path, color, style = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round))
        val last = values.last()
        drawCircle(color, 4.dp.toPx(), Offset(size.width, size.height - ((last - lo) / (hi - lo)).toFloat().coerceIn(0f, 1f) * size.height))
    }
}

/** The madebyshanxal logo, tinted to the theme. */
@Composable
fun MadeByShanxal(modifier: Modifier = Modifier, width: Dp = 148.dp) {
    Image(
        painterResource(R.drawable.made_by_shanxal), "made by shanxal",
        modifier.width(width),
        colorFilter = ColorFilter.tint(MaterialTheme.colorScheme.onSurfaceVariant),
    )
}

@Composable
fun VersionBadge() {
    Text(
        BuildConfig.VERSION_LABEL, style = MaterialTheme.typography.smallNumber, color = MaterialTheme.colorScheme.onPrimaryContainer,
        modifier = Modifier.background(MaterialTheme.colorScheme.primaryContainer, RoundedCornerShape(8.dp)).padding(horizontal = 8.dp, vertical = 3.dp),
    )
}

@Composable
fun EmptyState(title: String, body: String, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Surface(Modifier.size(72.dp), shape = MaterialShapes.Sunny.toShape(), color = MaterialTheme.colorScheme.primaryContainer) {
            Box(contentAlignment = Alignment.Center) { Icon(Icons.Rounded.Sensors, null, Modifier.size(34.dp), tint = MaterialTheme.colorScheme.onPrimaryContainer) }
        }
        Text(title, style = MaterialTheme.typography.titleMedium)
        Text(body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
}
