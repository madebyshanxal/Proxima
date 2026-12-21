// SPDX-License-Identifier: GPL-3.0-or-later
package dev.shanxal.proxima

import android.content.Intent
import android.hardware.usb.UsbManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.runtime.getValue
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.shanxal.proxima.core.Settings
import dev.shanxal.proxima.ui.LocalGraph
import dev.shanxal.proxima.ui.ProximaRoot
import dev.shanxal.proxima.ui.theme.ProximaTheme

class MainActivity : ComponentActivity() {

    private val graph get() = (application as ProximaApp).graph

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        handleUsb(intent)
        setContent {
            val settings by graph.settings.settings.collectAsStateWithLifecycle(initialValue = Settings())
            ProximaTheme(settings.theme, settings.dynamicColor) {
                // a themed surface under everything, so text and icons take the theme's colours
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    CompositionLocalProvider(LocalGraph provides graph) { ProximaRoot() }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleUsb(intent)
    }

    override fun onResume() {
        super.onResume()
        graph.shizuku.refresh()
        graph.monitor.refreshAdapter()
    }

    private fun handleUsb(intent: Intent?) {
        if (intent?.action == UsbManager.ACTION_USB_DEVICE_ATTACHED) {
            graph.monitor.refreshAdapter()
            if (graph.controller.scanning.value && graph.controller.useAdapter.value) graph.monitor.start()
        }
    }
}
