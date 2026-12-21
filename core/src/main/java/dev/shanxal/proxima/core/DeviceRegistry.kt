// SPDX-License-Identifier: GPL-3.0-or-later
package dev.shanxal.proxima.core

import android.os.SystemClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** Turns a device's readings into a combined distance. Implemented by the :ranging module. */
interface RangeEstimator {
    /** Called on the registry thread for every observation of [key]; returns the new estimate or null. */
    fun update(key: String, obs: Observation, ctx: RangeContext): Range?
    /** Re-evaluates (decays) an estimate without a new reading, e.g. when RTT goes quiet. */
    fun current(key: String, nowMs: Long): Range?
    fun forget(key: String)
    fun clear()
}

/** What the distance engine needs to know about a device besides the reading itself. */
data class RangeContext(val radio: Radio, val role: Role, val freqMhz: Int?, val txPowerDbm: Int?)

/** Rates a device for the room check. */
fun interface SuspicionScorer {
    fun score(device: Device, all: Map<String, Device>, sessionStartMs: Long): Suspicion
}

/**
 * Merges observations from every source into devices. All merging happens on one thread, so sources
 * can call [ingest] from any thread without locking. The UI reads [devices], published at most every
 * [publishIntervalMs].
 */
@OptIn(ExperimentalCoroutinesApi::class)
class DeviceRegistry(
    private val estimator: RangeEstimator,
    private val scorer: SuspicionScorer,
    private val publishIntervalMs: Long = 250,
    private val forgetAfterMs: Long = 10 * 60_000L,
) {
    private val thread = Dispatchers.Default.limitedParallelism(1)
    private val scope = CoroutineScope(SupervisorJob() + thread)
    private val inbox = Channel<Observation>(capacity = 8192, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    private val records = HashMap<String, Record>()
    private var dirty = false
    private var sessionStartMs = SystemClock.elapsedRealtime()

    private val _devices = MutableStateFlow<List<Device>>(emptyList())
    /** All current devices, nearest first. */
    val devices: StateFlow<List<Device>> = _devices.asStateFlow()

    private val _observations = MutableSharedFlow<Observation>(
        extraBufferCapacity = 1024, onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    /** Every observation after merging, for live per-device graphs. */
    val observations: SharedFlow<Observation> = _observations.asSharedFlow()

    private var loop: Job? = null

    init {
        loop = scope.launch {
            for (obs in inbox) {
                merge(obs)
                // drain whatever else is waiting before publishing
                while (true) {
                    val next = inbox.tryReceive().getOrNull() ?: break
                    merge(next)
                }
            }
        }
        scope.launch {
            while (true) {
                delay(publishIntervalMs)
                publish(force = false)
            }
        }
    }

    /** Thread-safe; never blocks. */
    fun ingest(obs: Observation) {
        inbox.trySend(obs)
    }

    /** Forgets every device (e.g. at the start of a room check). */
    fun clear() {
        scope.launch {
            records.clear()
            estimator.clear()
            sessionStartMs = SystemClock.elapsedRealtime()
            dirty = true
            publish(force = true)
        }
    }

    fun sessionStart(): Long = sessionStartMs

    private fun merge(obs: Observation) {
        val r = records.getOrPut(obs.key) { Record(obs.key, obs.radio, obs.role, obs.timeMs) }
        r.apply(obs)
        r.range = estimator.update(obs.key, obs, RangeContext(r.radio, r.role, r.freq, r.txPower)) ?: r.range
        dirty = true
        _observations.tryEmit(obs)
    }

    private fun publish(force: Boolean) {
        val now = SystemClock.elapsedRealtime()
        // drop devices not heard for a long time, and refresh decaying estimates
        val it = records.values.iterator()
        while (it.hasNext()) {
            val r = it.next()
            if (now - r.lastSeen > forgetAfterMs) {
                estimator.forget(r.key)
                it.remove()
                dirty = true
            } else {
                r.decayRates(now)
                val cur = estimator.current(r.key, now)
                if (cur != null && cur != r.range) {
                    r.range = cur
                    dirty = true
                }
            }
        }
        if (!dirty && !force) return
        dirty = false
        val plain = records.values.associate { it.key to it.toDevice(it.range, Suspicion(0, emptyList())) }
        val scored = plain.values.map { d -> d.copy(suspicion = scorer.score(d, plain, sessionStartMs)) }
        _devices.value = scored.sortedWith(
            compareBy<Device> { it.range?.distanceM ?: Double.MAX_VALUE }.thenByDescending { it.lastRssi ?: -200 },
        )
    }

    private class Record(val key: String, var radio: Radio, var role: Role, val firstSeen: Long) {
        var lastSeen = firstSeen
        var sightings = 0
        var name: String? = null
        var hidden = false
        var ssid: String? = null
        var address: String? = null
        var vendor: String? = null
        var model: String? = null
        var channel: Int? = null
        var freq: Int? = null
        var width: Int? = null
        var standard: String? = null
        var security: String? = null
        var rtt = false
        var cs = false
        var bonded = false
        var assoc: String? = null
        val probed = LinkedHashSet<String>()
        val services = LinkedHashSet<String>()
        val tags = LinkedHashSet<String>()
        val extra = LinkedHashMap<String, String>()
        var group: String? = null
        var lastRssi: Int? = null
        var lastReceiver = Receiver.PHONE
        var txPower: Int? = null
        var bytesUp = 0L
        var bytesDown = 0L
        var upRate = 0.0
        var downRate = 0.0
        private var winStart = firstSeen
        private var winUp = 0L
        private var winDown = 0L
        var range: Range? = null

        fun apply(o: Observation) {
            lastSeen = maxOf(lastSeen, o.timeMs)
            sightings++
            if (o.role != role && o.role == Role.CLIENT && role == Role.ADVERTISER) role = o.role
            o.rssi?.let { lastRssi = it; lastReceiver = o.receiver }
            o.freqMhz?.let { freq = it }
            o.txPowerDbm?.let { txPower = it }
            if (o.bytesUp != 0L || o.bytesDown != 0L) {
                bytesUp += o.bytesUp; bytesDown += o.bytesDown
                winUp += o.bytesUp; winDown += o.bytesDown
            }
            val p = o.patch ?: return
            p.name?.takeIf { it.isNotBlank() }?.let { name = it }
            p.hidden?.let { hidden = it }
            p.ssid?.takeIf { it.isNotBlank() }?.let { ssid = it; if (hidden) extra["revealed"] = "yes" }
            p.address?.let { address = it }
            p.vendor?.let { vendor = it }
            p.model?.let { model = it }
            p.channel?.let { channel = it }
            p.widthMhz?.let { width = it }
            p.standard?.let { standard = it }
            p.security?.let { security = it }
            p.rttCapable?.let { rtt = it }
            p.csCapable?.let { cs = it }
            p.bonded?.let { bonded = it }
            p.associatedTo?.let { assoc = it }
            p.probedSsids?.let { probed += it }
            p.services?.let { services += it }
            p.tags?.let { tags += it }
            p.extra?.let { extra.putAll(it) }
            p.group?.let { group = it }
        }

        fun decayRates(now: Long) {
            val dt = now - winStart
            if (dt >= 2000) {
                val a = 0.5
                upRate = a * (winUp * 1000.0 / dt) + (1 - a) * upRate
                downRate = a * (winDown * 1000.0 / dt) + (1 - a) * downRate
                winUp = 0; winDown = 0; winStart = now
            }
        }

        fun toDevice(range: Range?, s: Suspicion) = Device(
            key = key, radio = radio, role = role, firstSeenMs = firstSeen, lastSeenMs = lastSeen,
            sightings = sightings, name = name, hidden = hidden, ssid = ssid, address = address,
            vendor = vendor, model = model, channel = channel, freqMhz = freq, widthMhz = width,
            standard = standard, security = security, rttCapable = rtt, csCapable = cs, bonded = bonded,
            associatedTo = assoc, probedSsids = probed.toSet(), services = services.toSet(),
            tags = tags.toSet(), extra = extra.toMap(), group = group, lastRssi = lastRssi,
            lastReceiver = lastReceiver, txPowerDbm = txPower, bytesUp = bytesUp, bytesDown = bytesDown,
            upRate = upRate, downRate = downRate, range = range, suspicion = s,
        )
    }
}
