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

import com.yantaodi.taoplayer.feature.visualizer.resources.*
import org.jetbrains.compose.resources.StringResource

import com.yantaodi.taoplayer.core.model.AtmospherePreset
import com.yantaodi.taoplayer.core.model.ParticleMode
import com.yantaodi.taoplayer.core.model.PerformanceTier
import com.yantaodi.taoplayer.core.model.ReactivityLevel
import com.yantaodi.taoplayer.core.model.StorageConnectionState

/** String resources for the model's enums (core:model is plain JVM and has no resources). */

internal val AtmospherePreset.nameRes: StringResource
    get() = when (this) {
        AtmospherePreset.AURORA_FLOW -> Res.string.preset_aurora_flow
        AtmospherePreset.PULSE_RING -> Res.string.preset_pulse_ring
        AtmospherePreset.FLUID_NEBULA -> Res.string.preset_fluid_nebula
        AtmospherePreset.MIDNIGHT_OLED -> Res.string.preset_midnight_oled
    }

internal val AtmospherePreset.subtitleRes: StringResource
    get() = when (this) {
        AtmospherePreset.AURORA_FLOW -> Res.string.preset_aurora_flow_subtitle
        AtmospherePreset.PULSE_RING -> Res.string.preset_pulse_ring_subtitle
        AtmospherePreset.FLUID_NEBULA -> Res.string.preset_fluid_nebula_subtitle
        AtmospherePreset.MIDNIGHT_OLED -> Res.string.preset_midnight_oled_subtitle
    }

internal val ParticleMode.nameRes: StringResource
    get() = when (this) {
        ParticleMode.ORBIT_RING -> Res.string.particle_orbit_ring
        ParticleMode.QUANTUM_SEA -> Res.string.particle_quantum_sea
        ParticleMode.WAVE_HORIZON -> Res.string.particle_wave_horizon
        ParticleMode.NONE -> Res.string.particle_none
    }

internal val ReactivityLevel.nameRes: StringResource
    get() = when (this) {
        ReactivityLevel.GENTLE -> Res.string.reactivity_gentle
        ReactivityLevel.STANDARD -> Res.string.reactivity_standard
        ReactivityLevel.DYNAMIC -> Res.string.reactivity_dynamic
    }

internal val PerformanceTier.nameRes: StringResource
    get() = when (this) {
        PerformanceTier.AUTO -> Res.string.perf_auto
        PerformanceTier.HIGH_60FPS -> Res.string.perf_high_60fps
        PerformanceTier.ECO_30FPS -> Res.string.perf_eco_30fps
    }

internal val StorageConnectionState.nameRes: StringResource
    get() = when (this) {
        StorageConnectionState.DETACHED -> Res.string.storage_state_detached
        StorageConnectionState.PERMISSION_PENDING -> Res.string.storage_state_permission_pending
        StorageConnectionState.MOUNTING -> Res.string.storage_state_mounting
        StorageConnectionState.READY_SCANNING -> Res.string.storage_state_ready_scanning
        StorageConnectionState.READY -> Res.string.storage_state_ready
        StorageConnectionState.ERROR_UNSUPPORTED_FS -> Res.string.storage_state_error_unsupported_fs
        StorageConnectionState.ERROR_IO -> Res.string.storage_state_error_io
    }
