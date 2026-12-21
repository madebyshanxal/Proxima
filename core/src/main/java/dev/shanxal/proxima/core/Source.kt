// SPDX-License-Identifier: GPL-3.0-or-later
package dev.shanxal.proxima.core

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** State of one scanning source, shown on the Sources screen. */
data class SourceStatus(val state: State, val detail: String = "") {
    enum class State { OFF, STARTING, RUNNING, LIMITED, UNAVAILABLE, NEEDS_PERMISSION, ERROR }

    companion object {
        val Off = SourceStatus(State.OFF)
    }
}

/** A scanning source. start/stop are idempotent and may be called from the main thread. */
abstract class Source(val label: String) {
    protected val _status = MutableStateFlow(SourceStatus.Off)
    val status: StateFlow<SourceStatus> = _status.asStateFlow()

    abstract fun start()
    abstract fun stop()

    /** The device the user is homing in on, scanned with priority where the source can. */
    @Volatile var focusKey: String? = null
}
