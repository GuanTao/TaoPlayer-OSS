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

import androidx.compose.runtime.Composable
import com.yantaodi.taoplayer.core.model.AtmosphereConfig
import com.yantaodi.taoplayer.core.model.AtmospherePreset
import com.yantaodi.taoplayer.core.model.AudioFrameMetrics
import com.yantaodi.taoplayer.core.model.AudioTrack
import com.yantaodi.taoplayer.core.model.PlayContext
import com.yantaodi.taoplayer.core.model.VisualPalette
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

/**
 * Where the stage's colors come from (docs/ARCHITECTURE.md, extension point 7). The stage ships album art, cabin
 * ambient and spectral warmth ([OpenPaletteSources]); an extension can add more.
 *
 * [frameKey] and [palette] run on the GL thread. The renderer calls [frameKey] every frame and asks
 * for a new [palette] only when the key (or the config, track or cover palette) changes, so the key
 * must change rarely: a source that does not follow the music returns a constant.
 */
interface PaletteSource {
    /** Stored in the preferences; never rename an id that shipped. */
    val id: String

    @Composable
    fun label(): String

    fun frameKey(metrics: AudioFrameMetrics): Any? = null

    /** The palette before the preset's dark base ([VisualPaletteResolver.resolve] applies it). */
    fun palette(config: AtmosphereConfig, track: AudioTrack?, extractedArtPalette: VisualPalette?, frameKey: Any?): VisualPalette
}

/** A tab of the library drawer, shown before the stage's own tabs. */
interface StageLibraryTab {
    @Composable
    fun title(): String

    /** [onInteraction]: call on every tap, it keeps the HUD up. */
    @Composable
    fun Content(onInteraction: () -> Unit)
}

/**
 * What a closed edition adds to the open stage (docs/ARCHITECTURE.md, extension point 8). Every slot is optional;
 * [NONE] is the open stage.
 */
interface StageExtension {
    /** Added after the stage's own palette sources. */
    val paletteSources: List<PaletteSource> get() = emptyList()

    /** The palette source when the user never picked one, or picked one this build does not know. */
    val defaultPaletteSource: String? get() = null

    /**
     * Shown before "BPM" in the HUD (the closed edition: the live mood). Called during composition;
     * keep the state it reads coarse, the HUD recomposes whenever it changes.
     */
    @Composable
    fun hudPrefix(metrics: () -> AudioFrameMetrics): String? = null

    val libraryTab: StageLibraryTab? get() = null

    /** A preset shown instead of the user's while [context] plays (null: the user's preset). */
    fun presetOverride(context: Flow<PlayContext>): Flow<AtmospherePreset?> = flowOf(null)

    /** The user picked a preset by hand while [context] played. */
    suspend fun onPresetPicked(context: PlayContext) = Unit

    /** Extra rows under the presets of the atmosphere studio. */
    @Composable
    fun StudioPresetExtras(onInteraction: () -> Unit) = Unit

    companion object {
        val NONE: StageExtension = object : StageExtension {}
    }
}

/** The palette sources of a stage: the open ones, then the extension's. */
class PaletteSources(extension: StageExtension) {

    val all: List<PaletteSource> = OpenPaletteSources.all + extension.paletteSources

    private val default: PaletteSource =
        extension.defaultPaletteSource?.let(::find) ?: OpenPaletteSources.SpectralWarmth

    private fun find(id: String): PaletteSource? = all.firstOrNull { it.id == id }

    /** The stored choice, or the default when there is none or this build does not know it. */
    fun resolve(id: String?): PaletteSource = id?.let(::find) ?: default
}
