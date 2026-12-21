// SPDX-License-Identifier: GPL-3.0-or-later
package dev.shanxal.proxima.ui

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.MeetingRoom
import androidx.compose.material.icons.rounded.Radar
import androidx.compose.material.icons.rounded.SettingsInputAntenna
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationItemIconPosition
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ShortNavigationBar
import androidx.compose.material3.ShortNavigationBarItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import dev.shanxal.proxima.core.Settings

/** Runtime permissions the scanners need. Camera is asked for only on the camera check. */
fun requiredPermissions(): List<String> = buildList {
    add(Manifest.permission.ACCESS_FINE_LOCATION)
    add(Manifest.permission.ACCESS_COARSE_LOCATION)
    add(Manifest.permission.NEARBY_WIFI_DEVICES)
    add(Manifest.permission.BLUETOOTH_SCAN)
    add(Manifest.permission.BLUETOOTH_CONNECT)
    add(Manifest.permission.POST_NOTIFICATIONS)
    if (Build.VERSION.SDK_INT >= 36) add(Manifest.permission.RANGING)
}

fun Context.missingPermissions(): List<String> =
    requiredPermissions().filter { ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED }

private data class Tab(val route: String, val label: String, val icon: androidx.compose.ui.graphics.vector.ImageVector)

private val tabs = listOf(
    Tab("nearby", "Nearby", Icons.Rounded.Radar),
    Tab("room", "Room check", Icons.Rounded.MeetingRoom),
    Tab("tools", "Tools", Icons.Rounded.Build),
    Tab("sources", "Sources", Icons.Rounded.SettingsInputAntenna),
)

fun keyArg(key: String): String = Uri.encode(key)

@Composable
fun ProximaRoot() {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current
    var permissionTick by remember { mutableIntStateOf(0) }
    // re-check when returning from system settings
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { permissionTick++ }
    }
    val missing = remember(permissionTick) { context.missingPermissions() }
    val essentialMissing = missing.any {
        it == Manifest.permission.ACCESS_FINE_LOCATION || it == Manifest.permission.BLUETOOTH_SCAN || it == Manifest.permission.NEARBY_WIFI_DEVICES
    }
    if (essentialMissing) {
        PermissionsScreen(onDone = { permissionTick++ })
        return
    }

    val nav = rememberNavController()
    val back by nav.currentBackStackEntryAsState()
    val current = back?.destination?.route
    val showBar = tabs.any { it.route == current }
    Scaffold(
        bottomBar = {
            if (showBar) ShortNavigationBar {
                tabs.forEach { t ->
                    ShortNavigationBarItem(
                        selected = current == t.route,
                        onClick = { if (current != t.route) nav.navigate(t.route) { popUpTo("nearby") { saveState = true }; launchSingleTop = true; restoreState = true } },
                        icon = { Icon(t.icon, null, Modifier.size(22.dp)) },
                        label = { Text(t.label, style = MaterialTheme.typography.labelMedium, maxLines = 1) },
                        iconPosition = NavigationItemIconPosition.Top,
                    )
                }
            }
        },
    ) { pad ->
        // only the bottom bar's space is taken here; each screen handles the status bar itself
        val bottom = if (showBar) pad.calculateBottomPadding() else 0.dp
        Box(Modifier.fillMaxSize().padding(bottom = bottom).consumeWindowInsets(PaddingValues(bottom = bottom))) {
            ProximaNavHost(nav)
        }
    }
}

@Composable
private fun ProximaNavHost(nav: NavHostController) {
    NavHost(
        nav, startDestination = "nearby",
        enterTransition = { fadeIn() + slideInHorizontally { it / 10 } },
        exitTransition = { fadeOut() + slideOutHorizontally { -it / 12 } },
        popEnterTransition = { fadeIn() + scaleIn(initialScale = 0.98f) },
        popExitTransition = { fadeOut() + slideOutHorizontally { it / 10 } },
    ) {
        composable("nearby") { NearbyScreen(nav) }
        composable("room") { RoomCheckScreen(nav) }
        composable("tools") { ToolsScreen(nav) }
        composable("sources") { SourcesScreen(nav) }
        composable("settings") { SettingsScreen(nav) }
        composable("network") { NetworkCheckScreen(nav) }
        composable("camera") { CameraCheckScreen(nav) }
        composable("device/{key}") { e -> DeviceScreen(nav, Uri.decode(e.arguments?.getString("key").orEmpty())) }
        composable("homing/{key}") { e -> HomingScreen(nav, Uri.decode(e.arguments?.getString("key").orEmpty())) }
    }
}

/** Collects Settings with a default while loading. */
@Composable
fun rememberSettings(): Settings {
    val g = LocalGraph.current
    val s by g.settings.settings.collectAsStateWithLifecycle(initialValue = Settings())
    return s
}
