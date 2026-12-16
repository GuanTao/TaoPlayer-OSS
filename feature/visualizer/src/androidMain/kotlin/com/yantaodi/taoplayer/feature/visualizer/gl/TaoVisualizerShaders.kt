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

/**
 * 3-Pass OpenGL ES 3.00 Visual Engine Shaders (uniform across Android 10–16):
 * - Pass 1 (Liquid Aura): Thin-film iridescent silk, glowing plasma filaments, aurora curtains & beat shockwaves.
 * - Pass 2 (Spectrum Ribbons): Continuous anti-aliased glowing neon splines & 3D concentric FFT orbital crowns.
 * - Pass 3 (Quantum Sparks): High-density additive chromatic particles orbiting & lifting off the audio field.
 */
object TaoVisualizerShaders {

    val LIQUID_VERTEX_SHADER = """
        #version 300 es
        layout(location = 0) in vec2 aPosition;
        out vec2 vUv;
        void main() {
            vUv = aPosition * 0.5 + 0.5;
            gl_Position = vec4(aPosition, 0.0, 1.0);
        }
    """.trimIndent()

    val LIQUID_FRAGMENT_SHADER = """
        #version 300 es
        precision highp float;

        in vec2 vUv;
        out vec4 fragColor;

        uniform vec2 uResolution;
        uniform float uTime;
        uniform int uPresetIndex;      // 0=AURORA_FLOW, 1=PULSE_RING, 2=FLUID_NEBULA, 3=MIDNIGHT_OLED
        uniform vec3 uBgColor;
        uniform vec3 uPrimaryColor;
        uniform vec3 uSecondaryColor;
        uniform vec3 uAccentColor;
        uniform float uSubBass;
        uniform float uBass;
        uniform float uMid;
        uniform float uTreble;
        uniform float uBeatPulse;
        uniform float uLiquidIntensity;
        uniform float uDarkBase;
        uniform float uSpectrum[32];

        mat2 rot(float a) {
            float c = cos(a);
            float s = sin(a);
            return mat2(c, -s, s, c);
        }

        // Smooth sample from 32-band live FFT spectrum
        float sampleSpec(float x) {
            float idx = clamp(x, 0.0, 1.0) * 31.0;
            int i0 = int(floor(idx));
            int i1 = min(i0 + 1, 31);
            return mix(uSpectrum[i0], uSpectrum[i1], fract(idx));
        }

        // Thin-film iridescent prism spectrum blended harmoniously with the active palette
        vec3 iridescentColor(float phase, float specBoost) {
            // Cosine rainbow dispersion shifted cleanly by phase
            vec3 prism = 0.52 + 0.48 * cos(6.28318 * (phase + vec3(0.00, 0.28, 0.62)));
            // Rich 3-stop palette wave
            float w1 = 0.5 + 0.5 * sin(phase * 6.28318);
            float w2 = 0.5 + 0.5 * cos(phase * 4.2 + 1.1);
            vec3 pal = mix(mix(uSecondaryColor, uPrimaryColor, w1), uAccentColor, w2 * 0.72);
            return mix(pal, prism * 1.15, 0.34 + specBoost * 0.22);
        }

        // Multi-octave organic curl/domain fluid
        float fluidField(vec2 p, float t) {
            float acc = 0.0;
            float amp = 0.54;
            mat2 r = rot(0.62);
            for (int i = 0; i < 4; i++) {
                p = r * p * 1.28 + vec2(
                    sin(p.y * 1.55 + t * 0.58),
                    cos(p.x * 1.42 - t * 0.50)
                ) * 0.46;
                acc += sin(p.x * 1.15 + cos(p.y * 1.25 + t * 0.42)) * amp;
                amp *= 0.52;
            }
            return acc;
        }

        void main() {
            float minDim = max(min(uResolution.x, uResolution.y), 1.0);
            vec2 p = ((vUv - 0.5) * uResolution / minDim) * 2.05;
            float dist = length(p);
            float angle = atan(p.y, p.x);
            float angleNorm = abs(angle) / 3.14159265;
            float localSpec = sampleSpec(angleNorm * 0.85 + 0.05);

            float t = uTime;

            // Domain warp with swirling fluid momentum
            vec2 q = vec2(
                fluidField(p * 0.90 + vec2(t * 0.06, -t * 0.05), t * 0.65),
                fluidField(p * 0.90 + vec2(3.1, 1.7) + vec2(-t * 0.05, t * 0.07), t * 0.65 + 1.9)
            );
            vec2 rVec = vec2(
                fluidField(p * 1.18 + q * (0.72 + uBass * 0.32) + vec2(1.4, -2.2), t * 0.52),
                fluidField(p * 1.18 - q * (0.65 + uMid * 0.28) + vec2(-2.6, 0.9), -t * 0.44)
            );

            float f1 = fluidField(p * 1.02 + rVec * (0.58 + uSubBass * 0.35 + uBeatPulse * 0.20), t * 0.48);
            float f2 = fluidField(p * 1.62 - q * 0.72 + rVec * 0.35, -t * 0.36 + 2.4);

            // Base velvety iridescent liquid body
            vec3 col = uBgColor;
            float bodyMask = smoothstep(-0.65, 0.90, f1) * uLiquidIntensity;
            vec3 silkCol1 = iridescentColor(f1 * 0.32 + t * 0.05 + q.x * 0.22, uTreble);
            vec3 silkCol2 = iridescentColor(f2 * 0.38 - t * 0.04 + rVec.y * 0.28 + 0.35, uMid);

            col = mix(col, silkCol1 * 0.58, bodyMask * 0.72);
            col = mix(col, silkCol2 * 0.75, smoothstep(-0.25, 0.95, f2) * 0.52 * uLiquidIntensity);

            // Sharp luminous liquid neon filaments (veins of iridescent light)
            float filament1 = exp(-abs(f1 - f2 * 0.85) * (9.5 - uBass * 2.5));
            float filament2 = exp(-abs(q.x + rVec.y * 0.90) * (12.0 - uMid * 3.0));
            vec3 veinCol1 = iridescentColor(f1 * 0.55 + t * 0.09 + 0.15, 0.8);
            vec3 veinCol2 = iridescentColor(f2 * 0.62 - t * 0.07 + 0.55, 0.9);
            float filamentGain = (0.42 + uMid * 0.48 + uTreble * 0.55 + uBeatPulse * 0.45) * uLiquidIntensity;
            col += veinCol1 * filament1 * 0.58 * filamentGain;
            col += veinCol2 * filament2 * 0.44 * filamentGain;

            // Preset 0: Sweeping Northern Lights Aurora Curtains
            if (uPresetIndex == 0) {
                float curtainX = p.x * 1.35 + sin(p.y * 1.8 + t * 0.45) * 0.42 + q.x * 0.38;
                float bandSpec = sampleSpec(clamp(vUv.x, 0.0, 1.0));
                float curtain = sin(curtainX * 3.8 + t * 0.75) * 0.5 + 0.5;
                curtain = pow(curtain, 3.2) * exp(-abs(p.y - sin(curtainX * 1.4 - t * 0.3) * 0.28) * 1.8);
                vec3 auroraCol = iridescentColor(curtainX * 0.22 + t * 0.08 + bandSpec * 0.25, bandSpec);
                col += auroraCol * curtain * (0.55 + bandSpec * 0.75 + uBeatPulse * 0.35);
            }

            // Preset 1: Deep Radial Vortex + Beat Shockwave Halo framing the 3D Orbital Crown
            if (uPresetIndex == 1) {
                float shockR = fract(t * 0.42) * 1.45;
                float shockWave = exp(-abs(dist - shockR) * 24.0) * (1.0 - shockR / 1.45) * (0.25 + uBeatPulse * 0.95);
                float radialRays = pow(0.5 + 0.5 * cos(angle * 16.0 - t * 1.2 + q.x * 2.0), 6.0) *
                                   exp(-abs(dist - (0.52 + localSpec * 0.32)) * 5.5);
                vec3 ringCol = iridescentColor(angleNorm * 0.9 + t * 0.08, localSpec);
                col += ringCol * (shockWave * 0.75 + radialRays * (0.28 + localSpec * 0.65));
            }

            // Central soft breathing prism glow
            float bloomR = 0.58 + uSubBass * 0.35 + uBeatPulse * 0.24;
            float centerGlow = exp(-dist * dist / max(0.16, bloomR * bloomR));
            vec3 coreCol = iridescentColor(t * 0.07 + 0.25, uBeatPulse);
            col += coreCol * centerGlow * (0.16 + uSubBass * 0.18 + uBeatPulse * 0.26) * max(0.35, uLiquidIntensity);

            // Subtle chromatic beat pulse rim
            float beatRing = exp(-abs(dist - (0.35 + (1.0 - uBeatPulse) * 0.75)) * 22.0) * uBeatPulse;
            col += uAccentColor * beatRing * 0.24 * max(0.35, uLiquidIntensity);

            // Sleek vignette for depth and HUD readability
            float vignette = smoothstep(2.35, 0.30, dist);
            col *= mix(0.38, 1.0, vignette);

            if (uDarkBase > 0.5) {
                col = mix(uBgColor, col, 0.46);
            }

            // ACES-like smooth filmic tone-mapping preserving vivid chromatic saturation
            col = (col * (2.25 * col + 0.05)) / (col * (2.10 * col + 0.58) + 0.06);
            col = clamp(col, 0.0, 1.0);

            fragColor = vec4(col, 1.0);
        }
    """.trimIndent()

    /**
     * Pass 2: Continuous Anti-Aliased Glowing Spectrum Ribbons & 3D Orbital Energy Crowns.
     * Each ribbon is a triangle strip with vertex attributes:
     *   aRibbon.x = u along ribbon [0..1]
     *   aRibbon.y = side [-1 or +1] across ribbon thickness
     *   aRibbon.z = ribbonIndex [0..5]
     */
    val RIBBON_VERTEX_SHADER = """
        #version 300 es
        precision highp float;

        layout(location = 0) in vec3 aRibbon;

        uniform vec2 uResolution;
        uniform float uTime;
        uniform int uParticleMode; // 0=ORBIT_RING, 1=QUANTUM_SEA, 2=WAVE_HORIZON
        uniform float uSubBass;
        uniform float uBass;
        uniform float uMid;
        uniform float uTreble;
        uniform float uBeatPulse;
        uniform vec3 uPrimaryColor;
        uniform vec3 uSecondaryColor;
        uniform vec3 uAccentColor;
        uniform float uSpectrum[32];

        out float vCross;
        out float vAlong;
        out vec3 vColor;
        out float vEnergy;

        float sampleSpec(float x) {
            float idx = clamp(x, 0.0, 1.0) * 31.0;
            int i0 = int(floor(idx));
            int i1 = min(i0 + 1, 31);
            return mix(uSpectrum[i0], uSpectrum[i1], fract(idx));
        }

        vec3 ribbonIridescence(float phase) {
            vec3 prism = 0.55 + 0.45 * cos(6.28318 * (phase + vec3(0.0, 0.30, 0.64)));
            float m1 = 0.5 + 0.5 * sin(phase * 6.28318);
            vec3 pal = mix(mix(uSecondaryColor, uPrimaryColor, m1), uAccentColor, 0.5 + 0.5 * cos(phase * 4.5));
            return mix(pal, prism * 1.2, 0.42);
        }

        vec2 computeCurvePoint(float u, float rIdx, vec2 ndcScale, out float outSpec, out float outDepth) {
            float rNorm = rIdx / 5.0;
            if (uParticleMode == 0) {
                // Mode 0: 6 nested 3D holographic concentric FFT spectrum rings & Lissajous orbital arcs
                float angle = u * 6.2831853 + uTime * (0.20 + rNorm * 0.16) * (mod(rIdx, 2.0) < 0.5 ? 1.0 : -1.0);
                float symU = abs(fract(u * 2.0) * 2.0 - 1.0);
                float spec = sampleSpec(symU * 0.85 + rNorm * 0.15);
                outSpec = spec;

                float baseR = 0.24 + rNorm * 0.42;
                float petals = sin(angle * (4.0 + rIdx * 2.0) + uTime * (1.8 + rNorm)) * (0.015 + uMid * 0.045);
                float freqSpike = pow(spec, 1.35) * (0.08 + rNorm * 0.15) + uBeatPulse * (0.045 + rNorm * 0.045);
                float r = baseR + freqSpike + petals;

                float tiltX = 0.38 + sin(uTime * 0.28 + rIdx * 0.6) * 0.22;
                float tiltY = cos(uTime * 0.22 + rIdx * 0.9) * 0.18;
                float x3 = cos(angle) * r;
                float y3 = sin(angle) * r * cos(tiltX) + sin(angle * 2.0 + uTime) * tiltY * 0.16;
                float z3 = sin(angle) * r * sin(tiltX) + 1.55;

                float persp = 1.35 / max(0.55, z3);
                outDepth = clamp((persp - 0.58) * 1.6, 0.25, 1.0);
                return vec2(x3 * persp * ndcScale.x, y3 * persp * ndcScale.y + 0.07);
            } else if (uParticleMode == 1) {
                // Mode 1: 6 layered 3D Aurora Silk Wave Ribbons floating in depth
                float xNorm = u * 2.0 - 1.0;
                float symX = abs(xNorm);
                float spec = sampleSpec(symX * 0.78 + rNorm * 0.22);
                outSpec = spec;

                float env = exp(-symX * symX * 1.15);
                float yBase = (rNorm - 0.48) * 0.50;
                float waveA = sin(xNorm * (3.2 + rIdx * 0.9) + uTime * (1.1 + rNorm * 0.45) + rIdx * 1.2);
                float waveB = cos(xNorm * (6.8 - rIdx * 0.5) - uTime * 1.7 + rIdx) * 0.45;
                float audioLift = (0.06 + spec * 0.26 + uBass * 0.10 + uBeatPulse * 0.08) * env;
                float y = yBase + (waveA + waveB) * audioLift + spec * 0.13 * env;

                outDepth = mix(0.45, 1.0, 1.0 - abs(rNorm - 0.5) * 1.2);
                return vec2(xNorm * 1.04, y + 0.07);
            } else {
                // Mode 2: 6 intertwined Cybernetic Plasma Audio Waveforms spanning edge-to-edge
                float xNorm = u * 2.0 - 1.0;
                float symX = abs(xNorm);
                float spec = sampleSpec(symX * 0.92);
                outSpec = spec;

                float env = exp(-symX * symX * 1.55);
                float mirrorSign = mod(rIdx, 2.0) < 0.5 ? 1.0 : -1.0;
                float harmonic = sin(xNorm * (4.5 + rIdx * 1.8) + uTime * (1.8 + rNorm * 0.9) * mirrorSign + rIdx * 1.7);
                float detail = sin(xNorm * 16.0 - uTime * 3.8 + rIdx * 2.1) * (0.015 + uTreble * 0.065);
                float offsetY = (rNorm - 0.5) * 0.18;
                float y = offsetY + (harmonic * (0.05 + spec * 0.32 + uBeatPulse * 0.10) + detail) * env * mirrorSign;

                outDepth = 0.55 + 0.45 * env;
                return vec2(xNorm * 1.02, y + 0.07);
            }
        }

        void main() {
            float u = aRibbon.x;
            float side = aRibbon.y;
            float rIdx = aRibbon.z;
            float minDim = max(min(uResolution.x, uResolution.y), 1.0);
            vec2 ndcScale = vec2(minDim / max(uResolution.x, 1.0), minDim / max(uResolution.y, 1.0));

            float spec = 0.0;
            float depth = 1.0;
            float du = 0.006;

            vec2 p0 = computeCurvePoint(u, rIdx, ndcScale, spec, depth);
            float dummySpec = 0.0;
            float dummyDepth = 1.0;
            vec2 p1 = computeCurvePoint(u + du, rIdx, ndcScale, dummySpec, dummyDepth);

            vec2 tangent = p1 - p0;
            float tLen = length(tangent);
            vec2 normal = tLen > 0.00001 ? vec2(-tangent.y, tangent.x) / tLen : vec2(0.0, 1.0);
            normal *= ndcScale;

            float baseWidth = (uParticleMode == 1) ? 0.052 : 0.032;
            float thickness = baseWidth * (0.68 + spec * 1.15 + uBeatPulse * 0.45) * depth;

            vec2 finalPos = p0 + normal * (side * thickness);

            vCross = side;
            vAlong = u;
            vEnergy = clamp(0.32 + spec * 0.85 + uBeatPulse * 0.38, 0.25, 1.45) * depth;
            vColor = ribbonIridescence(u * 0.85 + rIdx * 0.16 + uTime * 0.09 + spec * 0.25);

            gl_Position = vec4(finalPos, 0.0, 1.0);
        }
    """.trimIndent()

    val RIBBON_FRAGMENT_SHADER = """
        #version 300 es
        precision highp float;

        in float vCross;
        in float vAlong;
        in vec3 vColor;
        in float vEnergy;
        out vec4 fragColor;

        void main() {
            float d = abs(vCross);
            float core = exp(-d * d * 42.0);
            float midGlow = exp(-d * d * 8.5);
            float outerAura = pow(max(0.0, 1.0 - d), 2.4);

            float edgeFade = smoothstep(0.0, 0.03, vAlong) * smoothstep(1.0, 0.97, vAlong);

            vec3 col = vColor * (midGlow * 0.82 + outerAura * 0.36) + vec3(1.0) * core * 0.88;
            float intensity = (midGlow * 0.72 + core * 0.92 + outerAura * 0.22) * vEnergy * edgeFade;

            fragColor = vec4(col * intensity * 0.78, clamp(intensity, 0.0, 1.0));
        }
    """.trimIndent()

    /**
     * Pass 3: High-density Chromatic Quantum Sparks & Starlight Motes synced to all 32 FFT bands.
     */
    val PARTICLE_VERTEX_SHADER = """
        #version 300 es
        precision highp float;

        layout(location = 0) in vec4 aSeed;

        uniform vec2 uResolution;
        uniform float uTime;
        uniform int uParticleMode; // 0=ORBIT_RING, 1=QUANTUM_SEA, 2=WAVE_HORIZON
        uniform float uSubBass;
        uniform float uBass;
        uniform float uMid;
        uniform float uTreble;
        uniform float uBeatPulse;
        uniform vec3 uPrimaryColor;
        uniform vec3 uSecondaryColor;
        uniform vec3 uAccentColor;
        uniform float uSpectrum[32];

        out vec3 vColor;
        out float vAlpha;

        float sampleSpec(float x) {
            float idx = clamp(x, 0.0, 1.0) * 31.0;
            int i0 = int(floor(idx));
            int i1 = min(i0 + 1, 31);
            return mix(uSpectrum[i0], uSpectrum[i1], fract(idx));
        }

        vec3 sparkIridescence(float phase) {
            vec3 prism = 0.56 + 0.44 * cos(6.28318 * (phase + vec3(0.05, 0.35, 0.70)));
            vec3 pal = mix(mix(uPrimaryColor, uSecondaryColor, 0.5 + 0.5 * sin(phase * 6.28)), uAccentColor, 0.45);
            return mix(pal, prism * 1.25, 0.50);
        }

        void main() {
            float id = aSeed.x;
            float layer = aSeed.y;
            float phase = aSeed.z;
            float sizeSeed = aSeed.w;

            float minDim = max(min(uResolution.x, uResolution.y), 1.0);
            vec2 ndcScale = vec2(minDim / max(uResolution.x, 1.0), minDim / max(uResolution.y, 1.0));
            float spec = sampleSpec(fract(id * 3.0 + layer * 0.5));
            vec2 pos = vec2(0.0);
            float depth = 0.6;
            float alpha = 0.75;
            float pointScale = 1.0;

            if (uParticleMode == 0) {
                float angle = id * 6.2831853 + uTime * (0.14 + layer * 0.24) * (layer > 0.5 ? -1.0 : 1.0);
                float baseR = mix(0.20, 0.88, pow(layer, 0.85));
                float r = baseR + spec * 0.20 + uBeatPulse * (0.08 + layer * 0.14) + sin(angle * 5.0 + uTime * 2.0) * 0.04;

                float tilt = 0.40 + sin(uTime * 0.25) * 0.14;
                float x3 = cos(angle) * r;
                float y3 = sin(angle) * r * cos(tilt) + (phase - 0.5) * 0.18 * layer;
                float z3 = sin(angle) * r * sin(tilt) + 1.52;

                float persp = 1.35 / max(0.45, z3);
                pos = vec2(x3 * persp * ndcScale.x, y3 * persp * ndcScale.y + 0.07);
                depth = clamp((persp - 0.52) * 1.5, 0.0, 1.0);
                pointScale = (0.55 + sizeSeed * 1.45) * persp * (0.9 + spec * 0.8 + uBeatPulse * 0.55);
                alpha = (0.35 + depth * 0.60) * (0.65 + spec * 0.55 + uTreble * 0.35);
            } else if (uParticleMode == 1) {
                float cols = 48.0;
                float idx = floor(id * 2160.0);
                float gx = mod(idx, cols) / cols - 0.5;
                float gz = fract(floor(idx / cols) / 45.0 + uTime * (0.045 + uBass * 0.04));

                float z3 = mix(0.45, 2.9, gz);
                float x3 = gx * 3.8 + sin(phase * 12.0 + uTime * 0.8) * 0.12;
                float wave = sin(x3 * 2.4 + uTime * 1.6 + phase) * cos(z3 * 2.9 - uTime * 1.4);
                float y3 = -0.32 + wave * (0.10 + spec * 0.28 + uMid * 0.14) + (sizeSeed - 0.3) * 0.38;

                float persp = 1.18 / z3;
                pos = vec2(x3 * persp * ndcScale.x, y3 * persp * ndcScale.y + 0.04);
                depth = clamp(1.0 - gz, 0.0, 1.0);
                pointScale = (0.50 + sizeSeed * 1.35) * persp * (0.85 + spec * 0.75 + uBeatPulse * 0.45);
                alpha = smoothstep(0.0, 0.18, gz) * smoothstep(1.0, 0.14, gz) * (0.45 + spec * 0.65 + uTreble * 0.35);
            } else {
                float xNorm = id * 2.0 - 1.0;
                float symX = abs(xNorm);
                float band = sampleSpec(symX);
                float drift = fract(phase + uTime * (0.08 + layer * 0.10));
                float dir = layer > 0.5 ? 1.0 : -1.0;
                float y = dir * (0.04 + drift * (0.42 + band * 0.45 + uBeatPulse * 0.18)) +
                          sin(xNorm * 6.0 + uTime * 2.0) * 0.08;

                pos = vec2(xNorm * 1.02 + sin(drift * 6.28 + phase * 8.0) * 0.03, y + 0.07);
                depth = 1.0 - drift;
                pointScale = (0.55 + sizeSeed * 1.35) * (0.8 + band * 0.9 + uBeatPulse * 0.55);
                alpha = sin(drift * 3.14159) * (0.45 + band * 0.70 + uTreble * 0.35);
            }

            float twinkle = 0.68 + 0.32 * sin(uTime * 6.5 + phase * 31.0);
            vColor = sparkIridescence(id * 1.2 + layer * 0.45 + uTime * 0.08 + spec * 0.35);
            vAlpha = clamp(alpha * twinkle, 0.0, 1.0);

            gl_Position = vec4(pos, 0.0, 1.0);
            gl_PointSize = clamp(pointScale * (minDim * 0.0115), 2.2, 30.0);
        }
    """.trimIndent()

    val PARTICLE_FRAGMENT_SHADER = """
        #version 300 es
        precision highp float;

        in vec3 vColor;
        in float vAlpha;
        out vec4 fragColor;

        void main() {
            vec2 c = gl_PointCoord - vec2(0.5);
            float d2 = dot(c, c);
            if (d2 > 0.25) discard;

            // Starlight bokeh with subtle crisp flare cross + hot core
            float halo = exp(-d2 * 15.0);
            float core = exp(-d2 * 56.0);
            float crossFlare = exp(-abs(c.x) * 28.0) * exp(-abs(c.y) * 9.0) +
                               exp(-abs(c.y) * 28.0) * exp(-abs(c.x) * 9.0);
            vec3 finalCol = vColor * (halo + crossFlare * 0.32) + vec3(1.0) * core * 0.75;
            float finalAlpha = clamp((halo * 0.85 + core * 0.55 + crossFlare * 0.25) * vAlpha, 0.0, 1.0);
            fragColor = vec4(finalCol * finalAlpha, finalAlpha);
        }
    """.trimIndent()
}
