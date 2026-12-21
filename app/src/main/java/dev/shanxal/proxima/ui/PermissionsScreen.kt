// SPDX-License-Identifier: GPL-3.0-or-later
package dev.shanxal.proxima.ui

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.provider.Settings as AndroidSettings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.Radar
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityCompat

@Composable
fun PermissionsScreen(onDone: () -> Unit) {
    val context = LocalContext.current
    var asked by remember { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        asked = true
        onDone()
    }
    val missing = context.missingPermissions()
    // after a refusal, Android won't show the prompt again for "don't ask again"; offer app settings then
    val blocked = asked && missing.any { p -> (context as? Activity)?.let { !ActivityCompat.shouldShowRequestPermissionRationale(it, p) } == true }

    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier.widthIn(max = 560.dp).fillMaxWidth().verticalScroll(rememberScrollState()).statusBarsPadding().navigationBarsPadding().padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Spacer(Modifier.height(12.dp))
            Surface(Modifier.size(84.dp), shape = MaterialShapes.Cookie9Sided.toShape(), color = MaterialTheme.colorScheme.primaryContainer) {
                Box(contentAlignment = Alignment.Center) { Icon(Icons.Rounded.Radar, null, Modifier.size(42.dp), tint = MaterialTheme.colorScheme.onPrimaryContainer) }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Proxima", style = MaterialTheme.typography.displaySmall)
                Spacer(Modifier.width(12.dp))
                VersionBadge()
            }
            Text(
                "Finds the Wi-Fi and Bluetooth devices around you, hidden ones included, and how far away each one is. " +
                    "Everything stays on this phone.",
                style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Panel {
                SectionLabel("What Proxima needs")
                Reason(Icons.Rounded.LocationOn, "Location", "Android only gives Wi-Fi and Bluetooth scan results to apps with location access. Proxima uses it to measure distance, never your position on a map.")
                Reason(Icons.Rounded.Wifi, "Nearby Wi-Fi devices", "For Wi-Fi RTT (precise distance to routers that support it) and Wi-Fi Direct discovery.")
                Reason(Icons.Rounded.Bluetooth, "Nearby devices (Bluetooth)", "To scan Bluetooth LE and Classic devices, read their names, and use Channel Sounding with your own paired gadgets.")
                Reason(Icons.Rounded.Notifications, "Notifications", "Shows that scanning is on, with a Stop button.")
            }
            Text("Location must also be switched on in quick settings for scans to return results.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Button(
                onClick = { launcher.launch(requiredPermissions().toTypedArray()) },
                modifier = Modifier.fillMaxWidth().height(56.dp),
            ) { Text("Allow and continue") }
            if (blocked) {
                TextButton(
                    onClick = {
                        context.startActivity(
                            Intent(AndroidSettings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)),
                        )
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Some permissions were refused: open app settings") }
            }
            Spacer(Modifier.height(8.dp))
            MadeByShanxal(Modifier.align(Alignment.CenterHorizontally))
        }
    }
}

@Composable
private fun Reason(icon: ImageVector, title: String, body: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Icon(icon, null, Modifier.padding(top = 2.dp).size(22.dp), tint = MaterialTheme.colorScheme.primary)
        Column {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
