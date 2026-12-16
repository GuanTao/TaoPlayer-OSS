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

package com.yantaodi.taoplayer.feature.visualizer.gl

import android.content.Context
import android.opengl.GLES30
import android.opengl.EGL14
import android.opengl.GLSurfaceView
import android.util.Log
import com.yantaodi.taoplayer.core.audioanalysis.AudioAnalysisEngine
import com.yantaodi.taoplayer.core.model.AtmosphereConfig
import com.yantaodi.taoplayer.core.model.AtmospherePreset
import com.yantaodi.taoplayer.core.model.AudioFrameMetrics
import com.yantaodi.taoplayer.core.model.AudioTrack
import com.yantaodi.taoplayer.core.model.ParticleMode
import com.yantaodi.taoplayer.core.model.PerformanceTier
import com.yantaodi.taoplayer.core.model.VisualPalette
import com.yantaodi.taoplayer.feature.visualizer.PaletteSource
import com.yantaodi.taoplayer.feature.visualizer.PaletteSources
import com.yantaodi.taoplayer.feature.visualizer.VisualPaletteResolver
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.atomic.AtomicReference
import javax.microedition.khronos.egl.EGL10
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.egl.EGLDisplay
import javax.microedition.khronos.opengles.GL10
import kotlin.random.Random

/**
 * 3-Pass OpenGL ES 3.0 visual engine:
 * - Pass 1: Liquid Iridescent Aura, Plasma Filaments & Beat Shockwaves
 * - Pass 2: 6 Continuous Anti-Aliased Glowing Spectrum Ribbons / 3D Orbital FFT Crowns
 * - Pass 3: High-Density Additive Chromatic Quantum Particles (up to 2,160 sparks)
 *
 * Zero-allocation frame loop with live 32-band FFT spectrum upload, smooth color interpolation,
 * and automatic GPU frame-pacing scaling for Android 10–16 head units.
 */
class TaoVisualizerRenderer(
    private val analysisEngine: AudioAnalysisEngine,
    /** The palette sources of the stage (open ones plus the extension's). */
    private val paletteSources: PaletteSources
) : GLSurfaceView.Renderer {

    private companion object {
        const val TAG = "TaoVisualizerGL"
        const val RIBBON_COUNT = 6
        const val RIBBON_SEGMENTS = 160
        const val VERTS_PER_RIBBON = (RIBBON_SEGMENTS + 1) * 2
        const val MAX_PARTICLES = 2160
        const val BALANCED_PARTICLES = 1280
        const val ECO_PARTICLES = 680

        // float32 keeps ~1e-3 s resolution only up to a few thousand seconds; shaders multiply time
        // by high frequencies, so an ever-growing uTime turns into visible jitter on long drives.
        const val SHADER_TIME_SOFT_WRAP = 1_024f  // wrap at the next track change past this
        const val SHADER_TIME_HARD_WRAP = 8_192f  // unconditional wrap (≈2+ hours of animation)
    }

    private var lastTrackForTime: AudioTrack? = null

    private val configRef = AtomicReference(AtmosphereConfig())
    private val trackRef = AtomicReference<AudioTrack?>(null)
    private val extractedPaletteRef = AtomicReference<VisualPalette?>(null)
    private val scaledSpectrum = FloatArray(AudioFrameMetrics.SPECTRUM_BAND_COUNT)

    // Smoothly interpolated live palette state (mutated in place, zero allocation)
    private var curBgR = 0.015f; private var curBgG = 0.025f; private var curBgB = 0.06f
    private var curPriR = 0.0f; private var curPriG = 0.92f; private var curPriB = 0.85f
    private var curSecR = 0.51f; private var curSecG = 0.22f; private var curSecB = 0.92f
    private var curAccR = 1.0f; private var curAccG = 0.30f; private var curAccB = 0.62f

    private var width = 1
    private var height = 1
    private var shaderTime = 0f
    private var lastFrameNs = 0L

    private var rollingFrameMs = 16.6f
    private var activeParticleCount = MAX_PARTICLES
    private var activeRibbonCount = RIBBON_COUNT
    private var autoQualityLevel = 2 // 2 = high, 1 = balanced, 0 = eco

    // Memoized palette inputs: resolve() allocates, so only recompute when an input actually changes
    private var lastPaletteConfig: AtmosphereConfig? = null
    private var lastPaletteTrack: AudioTrack? = null
    private var lastPaletteSource: PaletteSource? = null
    private var lastPaletteKey: Any? = null
    private var lastPaletteExtracted: VisualPalette? = null
    private var lastPaletteTarget: VisualPalette? = null

    // GL handles
    private var liquidProgram = 0
    private var ribbonProgram = 0
    private var particleProgram = 0
    private var quadVbo = 0
    private var ribbonVbo = 0
    private var particleVbo = 0

    // Uniform locations (Pass 1: Liquid)
    private var uLiqRes = -1; private var uLiqTime = -1; private var uLiqPreset = -1
    private var uLiqBg = -1; private var uLiqPri = -1; private var uLiqSec = -1; private var uLiqAcc = -1
    private var uLiqSub = -1; private var uLiqBass = -1; private var uLiqMid = -1; private var uLiqTreble = -1
    private var uLiqBeat = -1; private var uLiqIntensity = -1; private var uLiqDarkBase = -1
    private var uLiqSpec = -1

    // Uniform locations (Pass 2: Ribbons)
    private var uRibRes = -1; private var uRibTime = -1; private var uRibMode = -1
    private var uRibSub = -1; private var uRibBass = -1; private var uRibMid = -1; private var uRibTreble = -1
    private var uRibBeat = -1; private var uRibPri = -1; private var uRibSec = -1; private var uRibAcc = -1
    private var uRibSpec = -1

    // Uniform locations (Pass 3: Particles)
    private var uParRes = -1; private var uParTime = -1; private var uParMode = -1
    private var uParSub = -1; private var uParBass = -1; private var uParMid = -1; private var uParTreble = -1
    private var uParBeat = -1; private var uParPri = -1; private var uParSec = -1; private var uParAcc = -1
    private var uParSpec = -1

    fun updateConfig(config: AtmosphereConfig) {
        configRef.set(config)
    }

    fun updateTrack(track: AudioTrack?) {
        trackRef.set(track)
    }

    fun updateExtractedPalette(palette: VisualPalette?) {
        extractedPaletteRef.set(palette)
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        GLES30.glClearColor(0.01f, 0.015f, 0.04f, 1.0f)
        GLES30.glDisable(GLES30.GL_DEPTH_TEST)

        liquidProgram = linkProgram(
            TaoVisualizerShaders.LIQUID_VERTEX_SHADER,
            TaoVisualizerShaders.LIQUID_FRAGMENT_SHADER
        )
        ribbonProgram = linkProgram(
            TaoVisualizerShaders.RIBBON_VERTEX_SHADER,
            TaoVisualizerShaders.RIBBON_FRAGMENT_SHADER
        )
        particleProgram = linkProgram(
            TaoVisualizerShaders.PARTICLE_VERTEX_SHADER,
            TaoVisualizerShaders.PARTICLE_FRAGMENT_SHADER
        )

        cacheUniformLocations()
        initBuffers()
        lastFrameNs = System.nanoTime()
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        this.width = width.coerceAtLeast(1)
        this.height = height.coerceAtLeast(1)
        GLES30.glViewport(0, 0, this.width, this.height)
    }

    override fun onDrawFrame(gl: GL10?) {
        val config = configRef.get()
        val track = trackRef.get()

        var nowNs = System.nanoTime()
        var rawDtSec = if (lastFrameNs > 0L) ((nowNs - lastFrameNs) / 1_000_000_000f) else 0.016f
        if (config.performanceTier == PerformanceTier.ECO_30FPS && rawDtSec < 0.030f) {
            val sleepMs = ((0.033f - rawDtSec) * 1000f).toLong().coerceIn(1L, 20L)
            try {
                Thread.sleep(sleepMs)
            } catch (_: InterruptedException) {
            }
            // The frame timestamp is taken AFTER the pacing sleep. Taking it before made the next
            // frame's interval include this sleep (~33ms -> no sleep), so frames alternated
            // 33ms / 17ms (~40fps with judder) instead of a steady 30fps.
            nowNs = System.nanoTime()
            rawDtSec = (nowNs - lastFrameNs) / 1_000_000_000f
        }
        lastFrameNs = nowNs
        val dtSec = rawDtSec.coerceIn(0.001f, 0.05f)
        // Read after the pacing sleep so the frame shows the freshest analysis
        val metrics = analysisEngine.latestMetrics

        updatePerformanceBudget(rawDtSec * 1000f, config.performanceTier)

        val gain = config.reactivity.gainMultiplier
        val subBass = (metrics.subBass * gain).coerceIn(0f, 1.45f)
        val bass = (metrics.bass * gain).coerceIn(0f, 1.45f)
        val mid = (metrics.mid * gain).coerceIn(0f, 1.45f)
        val treble = (metrics.treble * gain).coerceIn(0f, 1.45f)
        val beat = (metrics.beatPulse * gain).coerceIn(0f, 1.45f)

        val srcSpec = metrics.spectrumBands
        val specLen = minOf(srcSpec.size, scaledSpectrum.size)
        for (i in 0 until specLen) {
            scaledSpectrum[i] = (srcSpec[i] * gain).coerceIn(0f, 1.45f)
        }

        val bpmFactor = (metrics.estimatedBpm / 104f).coerceIn(0.65f, 1.75f)
        val speed = if (metrics.isActive) {
            (0.46f + metrics.rmsEnergy * 0.92f) * bpmFactor
        } else {
            0.24f
        }
        shaderTime += dtSec * speed
        // Wrap where a visual discontinuity is natural (track change), or unconditionally if a
        // single track / loop runs for hours.
        val trackChanged = track !== lastTrackForTime
        lastTrackForTime = track
        if ((trackChanged && shaderTime > SHADER_TIME_SOFT_WRAP) || shaderTime > SHADER_TIME_HARD_WRAP) {
            shaderTime %= 64f
        }

        val target = resolvePaletteCached(config, track, metrics, extractedPaletteRef.get())
        interpolatePalette(target, (dtSec * 1.55f).coerceIn(0.01f, 0.20f))

        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)

        // Pass 1: Iridescent Liquid Aura, Plasma Filaments & Shockwaves
        if (liquidProgram != 0) {
            GLES30.glDisable(GLES30.GL_BLEND)
            GLES30.glUseProgram(liquidProgram)

            val presetIdx = when (config.preset) {
                AtmospherePreset.AURORA_FLOW -> 0
                AtmospherePreset.PULSE_RING -> 1
                AtmospherePreset.FLUID_NEBULA -> 2
                AtmospherePreset.MIDNIGHT_OLED -> 3
            }

            GLES30.glUniform2f(uLiqRes, width.toFloat(), height.toFloat())
            GLES30.glUniform1f(uLiqTime, shaderTime)
            GLES30.glUniform1i(uLiqPreset, presetIdx)
            GLES30.glUniform3f(uLiqBg, curBgR, curBgG, curBgB)
            GLES30.glUniform3f(uLiqPri, curPriR, curPriG, curPriB)
            GLES30.glUniform3f(uLiqSec, curSecR, curSecG, curSecB)
            GLES30.glUniform3f(uLiqAcc, curAccR, curAccG, curAccB)
            GLES30.glUniform1f(uLiqSub, subBass)
            GLES30.glUniform1f(uLiqBass, bass)
            GLES30.glUniform1f(uLiqMid, mid)
            GLES30.glUniform1f(uLiqTreble, treble)
            GLES30.glUniform1f(uLiqBeat, beat)
            GLES30.glUniform1f(uLiqIntensity, config.preset.liquidIntensity)
            GLES30.glUniform1f(uLiqDarkBase, if (config.preset.darkBase) 1f else 0f)
            if (uLiqSpec >= 0) GLES30.glUniform1fv(uLiqSpec, scaledSpectrum.size, scaledSpectrum, 0)

            GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, quadVbo)
            GLES30.glEnableVertexAttribArray(0)
            GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, 0, 0)
            GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
            GLES30.glDisableVertexAttribArray(0)
        }

        val modeInt = when (config.particleMode) {
            ParticleMode.ORBIT_RING -> 0
            ParticleMode.QUANTUM_SEA -> 1
            ParticleMode.WAVE_HORIZON -> 2
            ParticleMode.NONE -> -1
        }

        // Pass 2: Glowing Continuous Neon Spectrum Ribbons / 3D Orbital Crowns
        if (ribbonProgram != 0 && modeInt >= 0) {
            GLES30.glEnable(GLES30.GL_BLEND)
            GLES30.glBlendFunc(GLES30.GL_ONE, GLES30.GL_ONE)
            GLES30.glUseProgram(ribbonProgram)

            GLES30.glUniform2f(uRibRes, width.toFloat(), height.toFloat())
            GLES30.glUniform1f(uRibTime, shaderTime)
            GLES30.glUniform1i(uRibMode, modeInt)
            GLES30.glUniform1f(uRibSub, subBass)
            GLES30.glUniform1f(uRibBass, bass)
            GLES30.glUniform1f(uRibMid, mid)
            GLES30.glUniform1f(uRibTreble, treble)
            GLES30.glUniform1f(uRibBeat, beat)
            GLES30.glUniform3f(uRibPri, curPriR, curPriG, curPriB)
            GLES30.glUniform3f(uRibSec, curSecR, curSecG, curSecB)
            GLES30.glUniform3f(uRibAcc, curAccR, curAccG, curAccB)
            if (uRibSpec >= 0) GLES30.glUniform1fv(uRibSpec, scaledSpectrum.size, scaledSpectrum, 0)

            GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, ribbonVbo)
            GLES30.glEnableVertexAttribArray(0)
            GLES30.glVertexAttribPointer(0, 3, GLES30.GL_FLOAT, false, 0, 0)
            for (r in 0 until activeRibbonCount) {
                GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, r * VERTS_PER_RIBBON, VERTS_PER_RIBBON)
            }
            GLES30.glDisableVertexAttribArray(0)
        }

        // Pass 3: Additive Chromatic Quantum Sparks
        if (particleProgram != 0 && modeInt >= 0) {
            GLES30.glEnable(GLES30.GL_BLEND)
            GLES30.glBlendFunc(GLES30.GL_ONE, GLES30.GL_ONE)
            GLES30.glUseProgram(particleProgram)

            GLES30.glUniform2f(uParRes, width.toFloat(), height.toFloat())
            GLES30.glUniform1f(uParTime, shaderTime)
            GLES30.glUniform1i(uParMode, modeInt)
            GLES30.glUniform1f(uParSub, subBass)
            GLES30.glUniform1f(uParBass, bass)
            GLES30.glUniform1f(uParMid, mid)
            GLES30.glUniform1f(uParTreble, treble)
            GLES30.glUniform1f(uParBeat, beat)
            GLES30.glUniform3f(uParPri, curPriR, curPriG, curPriB)
            GLES30.glUniform3f(uParSec, curSecR, curSecG, curSecB)
            GLES30.glUniform3f(uParAcc, curAccR, curAccG, curAccB)
            if (uParSpec >= 0) GLES30.glUniform1fv(uParSpec, scaledSpectrum.size, scaledSpectrum, 0)

            GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, particleVbo)
            GLES30.glEnableVertexAttribArray(0)
            GLES30.glVertexAttribPointer(0, 4, GLES30.GL_FLOAT, false, 0, 0)
            GLES30.glDrawArrays(GLES30.GL_POINTS, 0, activeParticleCount)
            GLES30.glDisableVertexAttribArray(0)
            GLES30.glDisable(GLES30.GL_BLEND)
        }
    }

    private fun updatePerformanceBudget(frameMs: Float, tier: PerformanceTier) {
        rollingFrameMs = rollingFrameMs * 0.94f + frameMs.coerceIn(5f, 80f) * 0.06f
        when (tier) {
            PerformanceTier.HIGH_60FPS -> {
                activeParticleCount = MAX_PARTICLES
                activeRibbonCount = RIBBON_COUNT
            }
            PerformanceTier.ECO_30FPS -> {
                activeParticleCount = ECO_PARTICLES
                activeRibbonCount = 4
            }
            PerformanceTier.AUTO -> {
                // Hysteresis: degrade quickly when slow, only upgrade once comfortably fast again.
                // Without it the particle count flaps around a threshold and causes visible stutter.
                autoQualityLevel = when (autoQualityLevel) {
                    2 -> if (rollingFrameMs > 28f) 0 else if (rollingFrameMs > 21f) 1 else 2
                    1 -> if (rollingFrameMs > 28f) 0 else if (rollingFrameMs < 18f) 2 else 1
                    else -> if (rollingFrameMs < 18f) 2 else if (rollingFrameMs < 24f) 1 else 0
                }
                when (autoQualityLevel) {
                    0 -> {
                        activeParticleCount = ECO_PARTICLES
                        activeRibbonCount = 4
                    }
                    1 -> {
                        activeParticleCount = BALANCED_PARTICLES
                        activeRibbonCount = 5
                    }
                    else -> {
                        activeParticleCount = MAX_PARTICLES
                        activeRibbonCount = RIBBON_COUNT
                    }
                }
            }
        }
    }

    private fun resolvePaletteCached(
        config: AtmosphereConfig,
        track: AudioTrack?,
        metrics: AudioFrameMetrics,
        extracted: VisualPalette?
    ): VisualPalette {
        // The source's per-frame key (a mood, a warmth step) decides when the palette moves
        val source = paletteSources.resolve(config.paletteSource)
        val key = source.frameKey(metrics)
        val cached = lastPaletteTarget
        if (cached != null &&
            config === lastPaletteConfig &&
            track === lastPaletteTrack &&
            source === lastPaletteSource &&
            key == lastPaletteKey &&
            extracted === lastPaletteExtracted
        ) {
            return cached
        }
        val resolved = VisualPaletteResolver.resolve(source, config, track, extracted, key)
        lastPaletteConfig = config
        lastPaletteTrack = track
        lastPaletteSource = source
        lastPaletteKey = key
        lastPaletteExtracted = extracted
        lastPaletteTarget = resolved
        return resolved
    }

    private fun interpolatePalette(t: VisualPalette, a: Float) {
        curBgR += (t.bgR - curBgR) * a; curBgG += (t.bgG - curBgG) * a; curBgB += (t.bgB - curBgB) * a
        curPriR += (t.primaryR - curPriR) * a; curPriG += (t.primaryG - curPriG) * a; curPriB += (t.primaryB - curPriB) * a
        curSecR += (t.secondaryR - curSecR) * a; curSecG += (t.secondaryG - curSecG) * a; curSecB += (t.secondaryB - curSecB) * a
        curAccR += (t.accentR - curAccR) * a; curAccG += (t.accentG - curAccG) * a; curAccB += (t.accentB - curAccB) * a
    }

    private fun initBuffers() {
        val vbos = IntArray(3)
        GLES30.glGenBuffers(3, vbos, 0)
        quadVbo = vbos[0]
        ribbonVbo = vbos[1]
        particleVbo = vbos[2]

        // 1. Full-screen quad
        val quadData = floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, quadVbo)
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, quadData.size * 4, toFloatBuffer(quadData), GLES30.GL_STATIC_DRAW)

        // 2. 6 continuous glowing ribbon triangle strips (u, side [-1/+1], ribbonIndex)
        val ribbonFloats = FloatArray(RIBBON_COUNT * VERTS_PER_RIBBON * 3)
        var ptr = 0
        for (r in 0 until RIBBON_COUNT) {
            val rFloat = r.toFloat()
            for (s in 0..RIBBON_SEGMENTS) {
                val u = s.toFloat() / RIBBON_SEGMENTS.toFloat()
                // Left/bottom edge vertex
                ribbonFloats[ptr++] = u
                ribbonFloats[ptr++] = -1f
                ribbonFloats[ptr++] = rFloat
                // Right/top edge vertex
                ribbonFloats[ptr++] = u
                ribbonFloats[ptr++] = 1f
                ribbonFloats[ptr++] = rFloat
            }
        }
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, ribbonVbo)
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, ribbonFloats.size * 4, toFloatBuffer(ribbonFloats), GLES30.GL_STATIC_DRAW)

        // 3. Deterministic seeded particles
        val rng = Random(20260401)
        val particleData = FloatArray(MAX_PARTICLES * 4)
        for (i in 0 until MAX_PARTICLES) {
            val base = i * 4
            particleData[base] = i.toFloat() / MAX_PARTICLES.toFloat()
            particleData[base + 1] = rng.nextFloat()
            particleData[base + 2] = rng.nextFloat()
            particleData[base + 3] = rng.nextFloat()
        }
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, particleVbo)
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, particleData.size * 4, toFloatBuffer(particleData), GLES30.GL_STATIC_DRAW)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
    }

    private fun cacheUniformLocations() {
        if (liquidProgram != 0) {
            uLiqRes = GLES30.glGetUniformLocation(liquidProgram, "uResolution")
            uLiqTime = GLES30.glGetUniformLocation(liquidProgram, "uTime")
            uLiqPreset = GLES30.glGetUniformLocation(liquidProgram, "uPresetIndex")
            uLiqBg = GLES30.glGetUniformLocation(liquidProgram, "uBgColor")
            uLiqPri = GLES30.glGetUniformLocation(liquidProgram, "uPrimaryColor")
            uLiqSec = GLES30.glGetUniformLocation(liquidProgram, "uSecondaryColor")
            uLiqAcc = GLES30.glGetUniformLocation(liquidProgram, "uAccentColor")
            uLiqSub = GLES30.glGetUniformLocation(liquidProgram, "uSubBass")
            uLiqBass = GLES30.glGetUniformLocation(liquidProgram, "uBass")
            uLiqMid = GLES30.glGetUniformLocation(liquidProgram, "uMid")
            uLiqTreble = GLES30.glGetUniformLocation(liquidProgram, "uTreble")
            uLiqBeat = GLES30.glGetUniformLocation(liquidProgram, "uBeatPulse")
            uLiqIntensity = GLES30.glGetUniformLocation(liquidProgram, "uLiquidIntensity")
            uLiqDarkBase = GLES30.glGetUniformLocation(liquidProgram, "uDarkBase")
            uLiqSpec = getArrayUniformLocation(liquidProgram, "uSpectrum")
        }
        if (ribbonProgram != 0) {
            uRibRes = GLES30.glGetUniformLocation(ribbonProgram, "uResolution")
            uRibTime = GLES30.glGetUniformLocation(ribbonProgram, "uTime")
            uRibMode = GLES30.glGetUniformLocation(ribbonProgram, "uParticleMode")
            uRibSub = GLES30.glGetUniformLocation(ribbonProgram, "uSubBass")
            uRibBass = GLES30.glGetUniformLocation(ribbonProgram, "uBass")
            uRibMid = GLES30.glGetUniformLocation(ribbonProgram, "uMid")
            uRibTreble = GLES30.glGetUniformLocation(ribbonProgram, "uTreble")
            uRibBeat = GLES30.glGetUniformLocation(ribbonProgram, "uBeatPulse")
            uRibPri = GLES30.glGetUniformLocation(ribbonProgram, "uPrimaryColor")
            uRibSec = GLES30.glGetUniformLocation(ribbonProgram, "uSecondaryColor")
            uRibAcc = GLES30.glGetUniformLocation(ribbonProgram, "uAccentColor")
            uRibSpec = getArrayUniformLocation(ribbonProgram, "uSpectrum")
        }
        if (particleProgram != 0) {
            uParRes = GLES30.glGetUniformLocation(particleProgram, "uResolution")
            uParTime = GLES30.glGetUniformLocation(particleProgram, "uTime")
            uParMode = GLES30.glGetUniformLocation(particleProgram, "uParticleMode")
            uParSub = GLES30.glGetUniformLocation(particleProgram, "uSubBass")
            uParBass = GLES30.glGetUniformLocation(particleProgram, "uBass")
            uParMid = GLES30.glGetUniformLocation(particleProgram, "uMid")
            uParTreble = GLES30.glGetUniformLocation(particleProgram, "uTreble")
            uParBeat = GLES30.glGetUniformLocation(particleProgram, "uBeatPulse")
            uParPri = GLES30.glGetUniformLocation(particleProgram, "uPrimaryColor")
            uParSec = GLES30.glGetUniformLocation(particleProgram, "uSecondaryColor")
            uParAcc = GLES30.glGetUniformLocation(particleProgram, "uAccentColor")
            uParSpec = getArrayUniformLocation(particleProgram, "uSpectrum")
        }
    }

    private fun getArrayUniformLocation(program: Int, name: String): Int {
        val direct = GLES30.glGetUniformLocation(program, name)
        return if (direct >= 0) direct else GLES30.glGetUniformLocation(program, "$name[0]")
    }

    private fun linkProgram(vertSrc: String, fragSrc: String): Int {
        val v = compileShader(GLES30.GL_VERTEX_SHADER, vertSrc)
        val f = compileShader(GLES30.GL_FRAGMENT_SHADER, fragSrc)
        if (v == 0 || f == 0) return 0

        val prog = GLES30.glCreateProgram()
        GLES30.glAttachShader(prog, v)
        GLES30.glAttachShader(prog, f)
        GLES30.glLinkProgram(prog)

        val status = IntArray(1)
        GLES30.glGetProgramiv(prog, GLES30.GL_LINK_STATUS, status, 0)
        GLES30.glDeleteShader(v)
        GLES30.glDeleteShader(f)

        if (status[0] == 0) {
            Log.e(TAG, "Program link error: ${GLES30.glGetProgramInfoLog(prog)}")
            GLES30.glDeleteProgram(prog)
            return 0
        }
        return prog
    }

    private fun compileShader(type: Int, src: String): Int {
        val shader = GLES30.glCreateShader(type)
        GLES30.glShaderSource(shader, src)
        GLES30.glCompileShader(shader)
        val status = IntArray(1)
        GLES30.glGetShaderiv(shader, GLES30.GL_COMPILE_STATUS, status, 0)
        if (status[0] == 0) {
            Log.e(TAG, "Shader compile error: ${GLES30.glGetShaderInfoLog(shader)}")
            GLES30.glDeleteShader(shader)
            return 0
        }
        return shader
    }

    private fun toFloatBuffer(data: FloatArray): FloatBuffer {
        return ByteBuffer.allocateDirect(data.size * 4)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
            .apply {
                put(data)
                position(0)
            }
    }
}

class TaoVisualizerGlView(
    context: Context,
    analysisEngine: AudioAnalysisEngine,
    paletteSources: PaletteSources
) : GLSurfaceView(context) {

    val visualizerRenderer = TaoVisualizerRenderer(analysisEngine, paletteSources)

    init {
        setEGLContextClientVersion(3)
        // Must precede setRenderer(). The default chooser demands RGB888 + 16-bit depth and throws
        // "No config chosen" on the GL thread (= process crash) when a head unit lacks it.
        setEGLConfigChooser(FallbackEs3ConfigChooser())
        preserveEGLContextOnPause = true
        setRenderer(visualizerRenderer)
        renderMode = RENDERMODE_CONTINUOUSLY
    }
}

/**
 * Picks an OpenGL ES 3 window config, degrading RGBA8888 -> RGB888 -> RGB565.
 * No depth / stencil: the renderer never enables depth testing.
 */
private class FallbackEs3ConfigChooser : GLSurfaceView.EGLConfigChooser {

    override fun chooseConfig(egl: EGL10, display: EGLDisplay): EGLConfig {
        for (attribs in Es3Support.candidateAttribLists()) {
            val count = IntArray(1)
            if (!egl.eglChooseConfig(display, attribs, null, 0, count) || count[0] <= 0) continue
            val configs = arrayOfNulls<EGLConfig>(count[0])
            if (!egl.eglChooseConfig(display, attribs, configs, configs.size, count)) continue
            configs.firstOrNull { it != null }?.let { return it }
        }
        throw IllegalArgumentException("No OpenGL ES 3 EGLConfig available")
    }
}

/**
 * Whether the display offers an OpenGL ES 3 window config that [FallbackEs3ConfigChooser] would
 * accept. Checked before a [TaoVisualizerGlView] is created: the chooser runs on the GL thread,
 * where its exception kills the whole process, playback service included (seen on emulator images
 * that expose only GLES 2). Play does not ship the app to such devices (glEsVersion 0x30000
 * required), so this is a safety net, not a supported mode.
 */
object Es3Support {

    private const val EGL_OPENGL_ES3_BIT_KHR = 0x0040
    private val CANDIDATES = arrayOf(
        intArrayOf(8, 8, 8, 8),
        intArrayOf(8, 8, 8, 0),
        intArrayOf(5, 6, 5, 0)
    )

    internal fun candidateAttribLists(): List<IntArray> = CANDIDATES.map { (r, g, b, a) ->
        intArrayOf(
            EGL10.EGL_RED_SIZE, r,
            EGL10.EGL_GREEN_SIZE, g,
            EGL10.EGL_BLUE_SIZE, b,
            EGL10.EGL_ALPHA_SIZE, a,
            EGL10.EGL_DEPTH_SIZE, 0,
            EGL10.EGL_STENCIL_SIZE, 0,
            EGL10.EGL_RENDERABLE_TYPE, EGL_OPENGL_ES3_BIT_KHR,
            EGL10.EGL_NONE
        )
    }

    val isAvailable: Boolean by lazy { probe() }

    private fun probe(): Boolean = try {
        val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        if (display == EGL14.EGL_NO_DISPLAY) {
            false
        } else {
            val version = IntArray(2)
            // eglInitialize is reference-counted per display; GLSurfaceView initializes it again
            if (!EGL14.eglInitialize(display, version, 0, version, 1)) {
                false
            } else {
                candidateAttribLists().any { attribs ->
                    val count = IntArray(1)
                    // EGL14's binding rejects a null configs array, so ask for one config
                    val configs = arrayOfNulls<android.opengl.EGLConfig>(1)
                    EGL14.eglChooseConfig(display, attribs, 0, configs, 0, 1, count, 0) && count[0] > 0
                }
            }
        }
    } catch (t: Throwable) {
        Log.w("TaoVisualizer", "OpenGL ES 3 probe failed", t)
        false
    }
}
