// SPDX-License-Identifier: GPL-3.0-or-later
package dev.shanxal.proxima.shizuku

import kotlin.system.exitProcess

/**
 * Runs inside Shizuku's shell-user process. It only runs a fixed list of commands, chosen by number;
 * no command text crosses the binder, so nothing else can be run through it.
 */
class ShellService : IShellService.Stub() {

    override fun run(command: Int, argument: String?): String {
        val cmd: List<String> = when (command) {
            CMD_GET_THROTTLE -> listOf("settings", "get", "global", "wifi_scan_throttle_enabled")
            CMD_SET_THROTTLE -> listOf("settings", "put", "global", "wifi_scan_throttle_enabled", if (argument == "1") "1" else "0")
            CMD_NEIGHBOURS -> listOf("ip", "neigh", "show")
            CMD_WIFI_STATUS -> listOf("cmd", "wifi", "status")
            else -> return ""
        }
        return runCatching {
            val p = ProcessBuilder(cmd).redirectErrorStream(true).start()
            val out = p.inputStream.bufferedReader().use { it.readText() }
            p.waitFor()
            out.take(64 * 1024)
        }.getOrElse { "error: ${it.message}" }
    }

    override fun destroy() {
        exitProcess(0)
    }

    companion object {
        const val CMD_GET_THROTTLE = 1
        const val CMD_SET_THROTTLE = 2
        const val CMD_NEIGHBOURS = 3
        const val CMD_WIFI_STATUS = 4
    }
}
