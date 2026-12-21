// SPDX-License-Identifier: GPL-3.0-or-later
package dev.shanxal.proxima.core

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json

enum class DistanceUnit { METRIC, IMPERIAL, FEET, YARDS, PACES }
enum class SignalUnit { DBM, PERCENT }
enum class FrequencyUnit { MHZ, GHZ }
enum class ThemeMode { SYSTEM, DARK, LIGHT }

/** Room type: how fast signals fade (path-loss exponent n). */
enum class Environment(val exponent: Double) {
    OPEN(2.0), HOME(2.7), OFFICE(3.1)
}

data class Settings(
    val distanceUnit: DistanceUnit = DistanceUnit.METRIC,
    val paceM: Double = 0.75,
    val signalUnit: SignalUnit = SignalUnit.DBM,
    val frequencyUnit: FrequencyUnit = FrequencyUnit.MHZ,
    val environment: Environment = Environment.HOME,
    val sound: Boolean = true,
    val haptics: Boolean = true,
    val classicScan: Boolean = true,
    val theme: ThemeMode = ThemeMode.SYSTEM,
    val dynamicColor: Boolean = false,
    val onboarded: Boolean = false,
    /** Per-device 1 m reference overrides from one-tap calibration: key -> dBm at 1 m. */
    val calibrations: Map<String, Double> = emptyMap(),
)

private val Context.store by preferencesDataStore("settings")

/** Settings persisted with DataStore. */
class SettingsRepository(private val context: Context) {
    private object K {
        val distance = stringPreferencesKey("distance_unit")
        val pace = doublePreferencesKey("pace_m")
        val signal = stringPreferencesKey("signal_unit")
        val freq = stringPreferencesKey("frequency_unit")
        val env = stringPreferencesKey("environment")
        val sound = booleanPreferencesKey("sound")
        val haptics = booleanPreferencesKey("haptics")
        val classic = booleanPreferencesKey("classic_scan")
        val theme = stringPreferencesKey("theme")
        val dynamic = booleanPreferencesKey("dynamic_color")
        val onboarded = booleanPreferencesKey("onboarded")
        val calibrations = stringPreferencesKey("calibrations")
    }

    private val json = Json { ignoreUnknownKeys = true }

    val settings: Flow<Settings> = context.store.data
        .catch { emit(androidx.datastore.preferences.core.emptyPreferences()) }
        .map { it.toSettings() }

    private inline fun <reified E : Enum<E>> Preferences.enumOr(key: Preferences.Key<String>, default: E): E =
        this[key]?.let { v -> enumValues<E>().firstOrNull { it.name == v } } ?: default

    private fun Preferences.toSettings() = Settings(
        distanceUnit = enumOr(K.distance, DistanceUnit.METRIC),
        paceM = (this[K.pace] ?: 0.75).coerceIn(0.4, 1.2),
        signalUnit = enumOr(K.signal, SignalUnit.DBM),
        frequencyUnit = enumOr(K.freq, FrequencyUnit.MHZ),
        environment = enumOr(K.env, Environment.HOME),
        sound = this[K.sound] ?: true,
        haptics = this[K.haptics] ?: true,
        classicScan = this[K.classic] ?: true,
        theme = enumOr(K.theme, ThemeMode.SYSTEM),
        dynamicColor = this[K.dynamic] ?: false,
        onboarded = this[K.onboarded] ?: false,
        calibrations = this[K.calibrations]?.let {
            runCatching { json.decodeFromString<Map<String, Double>>(it) }.getOrNull()
        } ?: emptyMap(),
    )

    suspend fun update(transform: (Settings) -> Settings) {
        context.store.edit { p ->
            val n = transform(p.toSettings())
            p[K.distance] = n.distanceUnit.name
            p[K.pace] = n.paceM
            p[K.signal] = n.signalUnit.name
            p[K.freq] = n.frequencyUnit.name
            p[K.env] = n.environment.name
            p[K.sound] = n.sound
            p[K.haptics] = n.haptics
            p[K.classic] = n.classicScan
            p[K.theme] = n.theme.name
            p[K.dynamic] = n.dynamicColor
            p[K.onboarded] = n.onboarded
            p[K.calibrations] = json.encodeToString(n.calibrations)
        }
    }
}
