/*
 * Copyright 2026 Yantao Digital Intelligence Inc
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.yantaodi.taoplayer.feature.visualizer

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.yantaodi.taoplayer.core.model.AtmosphereConfig
import com.yantaodi.taoplayer.core.model.AtmospherePreset
import com.yantaodi.taoplayer.core.model.ParticleMode
import com.yantaodi.taoplayer.core.model.PerformanceTier
import com.yantaodi.taoplayer.core.model.ReactivityLevel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import java.io.IOException

private val Context.atmosphereDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "tao_atmosphere_prefs",
    // A file corrupted by a power cut mid-write (ignition off) otherwise makes every edit() throw
    // CorruptionException forever: reads fall back to defaults via catch{} below, but no setting can
    // ever be saved again. These are cosmetic preferences, so start over with defaults instead.
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() }
)

class AtmospherePreferencesRepository(context: Context) {

    private val dataStore = context.applicationContext.atmosphereDataStore

    val configFlow: Flow<AtmosphereConfig> = dataStore.data
        .catch { e ->
            if (e is IOException) emit(emptyPreferences()) else throw e
        }
        .map { prefs ->
            val preset = prefs[KEY_PRESET]?.let { runCatching { AtmospherePreset.valueOf(it) }.getOrNull() }
                ?: AtmospherePreset.AURORA_FLOW
            val cabinIdx = prefs[KEY_CABIN_COLOR_IDX] ?: 0
            val particleMode = prefs[KEY_PARTICLE_MODE]?.let { runCatching { ParticleMode.valueOf(it) }.getOrNull() }
                ?: preset.defaultParticleMode
            val reactivity = prefs[KEY_REACTIVITY]?.let { runCatching { ReactivityLevel.valueOf(it) }.getOrNull() }
                ?: ReactivityLevel.STANDARD
            val perfTier = prefs[KEY_PERF_TIER]?.let { runCatching { PerformanceTier.valueOf(it) }.getOrNull() }
                ?: PerformanceTier.AUTO

            AtmosphereConfig(
                preset = preset,
                // As stored: ids this build does not know fall back to the stage's default
                paletteSource = prefs[KEY_COLOR_SOURCE],
                selectedCabinColorIndex = cabinIdx,
                particleMode = particleMode,
                reactivity = reactivity,
                performanceTier = perfTier
            )
        }

    suspend fun selectPreset(preset: AtmospherePreset) {
        dataStore.edit { prefs ->
            prefs[KEY_PRESET] = preset.name
            prefs[KEY_PARTICLE_MODE] = preset.defaultParticleMode.name
        }
    }

    /** [PaletteSource.id] of the user's choice. */
    suspend fun setPaletteSource(id: String) {
        dataStore.edit { prefs -> prefs[KEY_COLOR_SOURCE] = id }
    }

    /**
     * A switch of a [StageExtension], in the stage's preference file (one DataStore per file and
     * process, so an extension cannot open this file itself). Read errors give [default].
     */
    fun extensionFlag(key: String, default: Boolean): Flow<Boolean> = dataStore.data
        .catch { e -> if (e is IOException) emit(emptyPreferences()) else throw e }
        .map { it[booleanPreferencesKey(key)] ?: default }

    suspend fun setExtensionFlag(key: String, value: Boolean) {
        dataStore.edit { prefs -> prefs[booleanPreferencesKey(key)] = value }
    }

    suspend fun setCabinColorIndex(index: Int) {
        dataStore.edit { prefs ->
            prefs[KEY_CABIN_COLOR_IDX] = index
            prefs[KEY_COLOR_SOURCE] = OpenPaletteSources.CABIN_AMBIENT
        }
    }

    suspend fun setParticleMode(mode: ParticleMode) {
        dataStore.edit { prefs -> prefs[KEY_PARTICLE_MODE] = mode.name }
    }

    suspend fun setReactivity(level: ReactivityLevel) {
        dataStore.edit { prefs -> prefs[KEY_REACTIVITY] = level.name }
    }

    suspend fun setPerformanceTier(tier: PerformanceTier) {
        dataStore.edit { prefs -> prefs[KEY_PERF_TIER] = tier.name }
    }

    private companion object {
        val KEY_PRESET = stringPreferencesKey("preset")
        val KEY_COLOR_SOURCE = stringPreferencesKey("color_source")
        val KEY_CABIN_COLOR_IDX = intPreferencesKey("cabin_color_idx")
        val KEY_PARTICLE_MODE = stringPreferencesKey("particle_mode")
        val KEY_REACTIVITY = stringPreferencesKey("reactivity")
        val KEY_PERF_TIER = stringPreferencesKey("perf_tier")
    }
}
