// SPDX-License-Identifier: GPL-3.0-or-later
package dev.shanxal.proxima

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import dev.shanxal.proxima.core.DefaultScorer
import dev.shanxal.proxima.core.DeviceRegistry
import dev.shanxal.proxima.core.RoomCheckStore
import dev.shanxal.proxima.core.SettingsRepository
import dev.shanxal.proxima.core.Vendors
import dev.shanxal.proxima.discovery.NetworkCheck
import dev.shanxal.proxima.monitor.MonitorSource
import dev.shanxal.proxima.radio.BleScanner
import dev.shanxal.proxima.radio.ChannelSounding
import dev.shanxal.proxima.radio.ClassicScanner
import dev.shanxal.proxima.radio.WifiDirectScanner
import dev.shanxal.proxima.radio.WifiScanner
import dev.shanxal.proxima.ranging.RangingEngine
import dev.shanxal.proxima.shizuku.ShizukuBridge
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class ProximaApp : Application() {
    lateinit var graph: AppGraph
        private set

    override fun onCreate() {
        super.onCreate()
        graph = AppGraph(this)
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(ScanService.CHANNEL, getString(R.string.scan_channel), NotificationManager.IMPORTANCE_LOW).apply {
                description = getString(R.string.scan_channel_desc)
                setShowBadge(false)
            },
        )
    }
}

/** Everything the app shares, created once. */
class AppGraph(app: Application) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val settings = SettingsRepository(app)
    val vendors = Vendors(app)
    val engine = RangingEngine()
    val registry = DeviceRegistry(engine, DefaultScorer())
    val roomChecks = RoomCheckStore(app)
    private val emit = registry::ingest

    val wifi = WifiScanner(app, vendors, emit)
    val ble = BleScanner(app, vendors, emit)
    val classic = ClassicScanner(app, vendors, ble, emit)
    val wifiDirect = WifiDirectScanner(app, vendors, emit)
    val channelSounding = ChannelSounding(app, emit)
    val monitor = MonitorSource(app, vendors, emit)
    val networkCheck = NetworkCheck(app, vendors, emit)
    val shizuku = ShizukuBridge(app)
    val sensors = Sensors(app)
    val controller = ScanController(app, this)

    init {
        networkCheck.neighbours = { if (shizuku.state.value == ShizukuBridge.State.READY) shizuku.neighbours() else emptyMap() }
        channelSounding.checkCapabilities()
        scope.launch { roomChecks.load() }
        scope.launch(Dispatchers.IO) { vendors.preload() }
        // keep the engine in step with Settings and the motion sensor
        scope.launch { settings.settings.collect { engine.environment = it.environment; engine.calibrations = it.calibrations; classic.gapMs = 30_000 } }
        scope.launch { sensors.moving.collect { engine.moving = it } }
        scope.launch(Dispatchers.Main) { shizuku.attach() }
    }
}
