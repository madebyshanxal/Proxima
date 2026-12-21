// SPDX-License-Identifier: GPL-3.0-or-later
package dev.shanxal.proxima.shizuku

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import rikka.shizuku.Shizuku

/**
 * Optional Shizuku integration. With Shizuku running and Proxima allowed, it can switch Android's Wi-Fi
 * scan limit off (and back on), read the joined network's device list and Wi-Fi status. Proxima works
 * fully without it.
 */
class ShizukuBridge(private val context: Context) {

    enum class State { NOT_INSTALLED, NOT_RUNNING, NEEDS_PERMISSION, DENIED, READY }

    private val _state = MutableStateFlow(State.NOT_RUNNING)
    val state: StateFlow<State> = _state.asStateFlow()

    @Volatile private var service: IShellService? = null

    private val args by lazy {
        Shizuku.UserServiceArgs(ComponentName(context.packageName, ShellService::class.java.name))
            .daemon(false)
            .processNameSuffix("shell")
            .debuggable(false)
            .version(1)
    }

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            if (binder != null && binder.pingBinder()) service = IShellService.Stub.asInterface(binder)
        }
        override fun onServiceDisconnected(name: ComponentName?) { service = null }
    }

    private val binderReceived = Shizuku.OnBinderReceivedListener { refresh() }
    private val binderDead = Shizuku.OnBinderDeadListener { service = null; refresh() }
    private val permissionResult = Shizuku.OnRequestPermissionResultListener { _, result ->
        _state.value = if (result == PackageManager.PERMISSION_GRANTED) State.READY else State.DENIED
        if (result == PackageManager.PERMISSION_GRANTED) bind()
    }

    fun attach() {
        Shizuku.addBinderReceivedListenerSticky(binderReceived)
        Shizuku.addBinderDeadListener(binderDead)
        Shizuku.addRequestPermissionResultListener(permissionResult)
        refresh()
    }

    fun detach() {
        Shizuku.removeBinderReceivedListener(binderReceived)
        Shizuku.removeBinderDeadListener(binderDead)
        Shizuku.removeRequestPermissionResultListener(permissionResult)
    }

    fun refresh() {
        _state.value = when {
            !installed() -> State.NOT_INSTALLED
            !runCatching { Shizuku.pingBinder() }.getOrDefault(false) -> State.NOT_RUNNING
            Shizuku.isPreV11() -> State.NOT_RUNNING
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED -> State.READY.also { bind() }
            Shizuku.shouldShowRequestPermissionRationale() -> State.DENIED
            else -> State.NEEDS_PERMISSION
        }
    }

    fun requestPermission() {
        if (runCatching { Shizuku.pingBinder() }.getOrDefault(false)) Shizuku.requestPermission(REQUEST_CODE)
    }

    private fun installed(): Boolean = runCatching {
        context.packageManager.getPackageInfo("moe.shizuku.privileged.api", 0); true
    }.getOrDefault(false)

    private fun bind() {
        if (service != null) return
        runCatching { Shizuku.bindUserService(args, connection) }
    }

    private suspend fun run(command: Int, argument: String = ""): String? = withContext(Dispatchers.IO) {
        if (_state.value != State.READY) return@withContext null
        bind()
        val s = withTimeoutOrNull(3_000) {
            while (service == null) kotlinx.coroutines.delay(50)
            service
        } ?: return@withContext null
        runCatching { s.run(command, argument) }.getOrNull()
    }

    /** null = unknown. */
    suspend fun scanThrottleEnabled(): Boolean? = run(ShellService.CMD_GET_THROTTLE)?.trim()?.let {
        when (it) { "0" -> false; "1", "null" -> true; else -> null }
    }

    suspend fun setScanThrottle(enabled: Boolean): Boolean =
        run(ShellService.CMD_SET_THROTTLE, if (enabled) "1" else "0") != null

    /** IP -> MAC from the network's neighbour table. */
    suspend fun neighbours(): Map<String, String> {
        val text = run(ShellService.CMD_NEIGHBOURS) ?: return emptyMap()
        val re = Regex("^(\\d+\\.\\d+\\.\\d+\\.\\d+) dev \\S+ lladdr ([0-9a-fA-F:]{17})")
        return text.lineSequence().mapNotNull { re.find(it.trim())?.let { m -> m.groupValues[1] to m.groupValues[2].lowercase() } }.toMap()
    }

    suspend fun wifiStatus(): String? = run(ShellService.CMD_WIFI_STATUS)?.trim()

    companion object {
        const val REQUEST_CODE = 4711
    }
}
