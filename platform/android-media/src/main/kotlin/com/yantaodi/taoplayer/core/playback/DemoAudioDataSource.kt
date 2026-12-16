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

package com.yantaodi.taoplayer.core.playback

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.common.PlaybackException
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.TransferListener
import com.yantaodi.taoplayer.core.storage.TaoStorageCoordinator
import com.yantaodi.taoplayer.core.storage.UsbMassStorageEngine
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.sin

/**
 * Composite Media3 DataSource.Factory that routes:
 * - `tao-usb://` -> [UsbDataSource] (`libaums` FAT32 USB Mass Storage with 64KB read-ahead)
 * - `tao-demo://` -> [ProceduralWavDataSource] (zero-allocation synthesized WAV demo tracks)
 * - `content://`, `file://`, `http://` -> [DefaultDataSource] (MediaStore / local storage)
 */
@OptIn(UnstableApi::class)
class TaoDataSourceFactory(
    context: Context,
    private val storageCoordinator: TaoStorageCoordinator
) : DataSource.Factory {
    private val appContext = context.applicationContext
    private val defaultFactory = DefaultDataSource.Factory(appContext)

    override fun createDataSource(): DataSource {
        return RoutingDataSource(
            fallback = defaultFactory.createDataSource(),
            usbSource = UsbDataSource(storageCoordinator)
        )
    }
}

@OptIn(UnstableApi::class)
private class RoutingDataSource(
    private val fallback: DataSource,
    private val usbSource: UsbDataSource
) : DataSource {
    private val demoSource = ProceduralWavDataSource()
    private var active: DataSource? = null

    override fun addTransferListener(transferListener: TransferListener) {
        fallback.addTransferListener(transferListener)
        usbSource.addTransferListener(transferListener)
        demoSource.addTransferListener(transferListener)
    }

    override fun open(dataSpec: DataSpec): Long {
        active = when (dataSpec.uri.scheme) {
            UsbMassStorageEngine.USB_URI_SCHEME -> usbSource
            DemoTrackCatalog.SCHEME -> demoSource
            else -> fallback
        }
        return active!!.open(dataSpec)
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        return active?.read(buffer, offset, length) ?: C.RESULT_END_OF_INPUT
    }

    override fun getUri(): Uri? = active?.uri

    override fun close() {
        val current = active
        active = null
        current?.close()
    }
}

/**
 * Zero-allocation seekable procedural stereo 16-bit 44.1kHz WAV synthesizer.
 * Uses preallocated constant note tables and primitive output slots to avoid any GC pressure.
 */
@OptIn(UnstableApi::class)
private class ProceduralWavDataSource : BaseDataSource(/* isNetwork = */ false) {
    private companion object {
        const val SAMPLE_RATE = 44100
        const val CHANNELS = 2
        const val BYTES_PER_SAMPLE = 2
        const val FRAME_BYTES = CHANNELS * BYTES_PER_SAMPLE
        const val WAV_HEADER_SIZE = 44
        const val DURATION_SECONDS = 96
        const val DATA_BYTES = SAMPLE_RATE * DURATION_SECONDS * FRAME_BYTES
        const val TOTAL_BYTES = WAV_HEADER_SIZE + DATA_BYTES
        const val TWO_PI = 2.0 * PI

        // Preallocated note tables (zero allocation during read)
        val NEON_BASS_ROOTS = doubleArrayOf(55.0, 43.65, 65.41, 49.0)
        val NEON_ARP_NOTES = arrayOf(
            doubleArrayOf(220.0, 261.63, 329.63, 440.0, 523.25, 440.0, 329.63, 261.63),
            doubleArrayOf(174.61, 220.0, 261.63, 349.23, 440.0, 349.23, 261.63, 220.0),
            doubleArrayOf(261.63, 329.63, 392.0, 523.25, 659.25, 523.25, 392.0, 329.63),
            doubleArrayOf(196.0, 246.94, 293.66, 392.0, 493.88, 392.0, 293.66, 246.94)
        )
        val AURORA_CHORDS = arrayOf(
            doubleArrayOf(130.81, 196.0, 246.94, 329.63),
            doubleArrayOf(110.0, 164.81, 220.0, 261.63),
            doubleArrayOf(87.31, 130.81, 174.61, 220.0),
            doubleArrayOf(98.0, 146.83, 196.0, 246.94)
        )
        val VELVET_ROOTS = doubleArrayOf(73.42, 98.0, 65.41, 110.0)
        val STARLIGHT_ROOTS = doubleArrayOf(65.41, 73.42, 82.41, 73.42)
        val STARLIGHT_SCALE = doubleArrayOf(261.63, 293.66, 329.63, 392.0, 440.0, 523.25, 392.0, 329.63)
    }

    private var currentUri: Uri? = null
    private var trackStyle: DemoStyle = DemoStyle.NEON_HIGHWAY
    private var bytePosition: Long = 0L
    // Exclusive end of the readable range: honours DataSpec.length (Media3 DataSource contract)
    private var endPosition: Long = TOTAL_BYTES.toLong()
    private var opened = false
    private val wavHeader = buildWavHeader()

    // Reusable primitive output slots (zero boxing)
    private var outL: Double = 0.0
    private var outR: Double = 0.0

    private enum class DemoStyle {
        NEON_HIGHWAY,
        AURORA_NOCTURNE,
        VELVET_MIDNIGHT,
        STARLIGHT_RESONANCE
    }

    override fun open(dataSpec: DataSpec): Long {
        transferInitializing(dataSpec)
        currentUri = dataSpec.uri
        trackStyle = when (dataSpec.uri.host) {
            "aurora_nocturne" -> DemoStyle.AURORA_NOCTURNE
            "velvet_midnight" -> DemoStyle.VELVET_MIDNIGHT
            "starlight_resonance" -> DemoStyle.STARLIGHT_RESONANCE
            else -> DemoStyle.NEON_HIGHWAY
        }
        if (dataSpec.position > TOTAL_BYTES) {
            throw DataSourceException(PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE)
        }
        bytePosition = dataSpec.position.coerceAtLeast(0L)
        val available = TOTAL_BYTES - bytePosition
        val length = if (dataSpec.length != C.LENGTH_UNSET.toLong()) minOf(dataSpec.length, available) else available
        endPosition = bytePosition + length
        opened = true
        transferStarted(dataSpec)
        return length
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (bytePosition >= endPosition) return C.RESULT_END_OF_INPUT

        val remaining = (endPosition - bytePosition).toInt()
        val toRead = min(length, remaining)
        var written = 0

        while (written < toRead && bytePosition < WAV_HEADER_SIZE) {
            buffer[offset + written] = wavHeader[bytePosition.toInt()]
            bytePosition++
            written++
        }

        while (written < toRead) {
            val dataOffset = bytePosition - WAV_HEADER_SIZE
            val frameIndex = dataOffset / FRAME_BYTES
            val byteInFrame = (dataOffset % FRAME_BYTES).toInt()

            val t = frameIndex.toDouble() / SAMPLE_RATE.toDouble()
            synthesizeSample(trackStyle, t)

            val l16 = (outL.coerceIn(-0.98, 0.98) * 32767.0).toInt()
            val r16 = (outR.coerceIn(-0.98, 0.98) * 32767.0).toInt()

            if (byteInFrame == 0 && written + FRAME_BYTES <= toRead) {
                val pos = offset + written
                buffer[pos] = (l16 and 0xFF).toByte()
                buffer[pos + 1] = ((l16 shr 8) and 0xFF).toByte()
                buffer[pos + 2] = (r16 and 0xFF).toByte()
                buffer[pos + 3] = ((r16 shr 8) and 0xFF).toByte()
                bytePosition += FRAME_BYTES
                written += FRAME_BYTES
            } else {
                val b = when (byteInFrame) {
                    0 -> (l16 and 0xFF).toByte()
                    1 -> ((l16 shr 8) and 0xFF).toByte()
                    2 -> (r16 and 0xFF).toByte()
                    else -> ((r16 shr 8) and 0xFF).toByte()
                }
                buffer[offset + written] = b
                bytePosition++
                written++
            }
        }

        bytesTransferred(written)
        return written
    }

    override fun getUri(): Uri? = currentUri

    override fun close() {
        if (opened) {
            opened = false
            transferEnded()
        }
        currentUri = null
    }

    private fun synthesizeSample(style: DemoStyle, t: Double) {
        val fadeIn = min(1.0, t / 1.5)
        val fadeOut = min(1.0, (DURATION_SECONDS - t) / 2.5).coerceAtLeast(0.0)
        val env = fadeIn * fadeOut

        when (style) {
            DemoStyle.NEON_HIGHWAY -> synthNeonHighway(t)
            DemoStyle.AURORA_NOCTURNE -> synthAuroraNocturne(t)
            DemoStyle.VELVET_MIDNIGHT -> synthVelvetMidnight(t)
            DemoStyle.STARLIGHT_RESONANCE -> synthStarlightResonance(t)
        }
        outL *= env
        outR *= env
    }

    private fun synthNeonHighway(t: Double) {
        val beatDur = 60.0 / 124.0
        val beatPos = t / beatDur
        val beatFrac = beatPos - floor(beatPos)
        val barIndex = (floor(beatPos / 4.0).toInt()) and 3

        val kickFreq = 46.0 + 110.0 * exp(-beatFrac * 24.0)
        val kick = sin(TWO_PI * kickFreq * beatFrac * beatDur) * exp(-beatFrac * 8.5) * 0.48

        val eighthFrac = (beatPos * 2.0) - floor(beatPos * 2.0)
        val root = NEON_BASS_ROOTS[barIndex]
        val bassEnv = exp(-eighthFrac * 3.8)
        val bass = (sin(TWO_PI * root * t) * 0.7 + sin(TWO_PI * root * 2.0 * t) * 0.3) * bassEnv * 0.28

        val sixteenthIdx = (floor(beatPos * 4.0).toInt()) and 7
        val sixteenthFrac = (beatPos * 4.0) - floor(beatPos * 4.0)
        val arpFreq = NEON_ARP_NOTES[barIndex][sixteenthIdx]
        val arpEnv = exp(-sixteenthFrac * 6.0)
        val arpL = (sin(TWO_PI * arpFreq * t) + 0.35 * sin(TWO_PI * arpFreq * 2.0 * t)) * arpEnv * 0.16
        val arpR = (sin(TWO_PI * arpFreq * 1.003 * t) + 0.35 * sin(TWO_PI * arpFreq * 2.004 * t)) * arpEnv * 0.16

        val hatFrac = (beatPos + 0.5) - floor(beatPos + 0.5)
        val hat = (sin(TWO_PI * 6400.0 * t) * sin(TWO_PI * 9130.0 * t)) * exp(-hatFrac * 28.0) * 0.12

        val pad = sin(TWO_PI * root * 4.0 * t) * 0.08
        outL = kick + bass + arpL + hat + pad
        outR = kick + bass + arpR + hat + pad
    }

    private fun synthAuroraNocturne(t: Double) {
        val barIndex = (floor(t / 4.0).toInt()) and 3
        val chord = AURORA_CHORDS[barIndex]
        val breathe = 0.65 + 0.35 * sin(TWO_PI * 0.18 * t)
        var padL = 0.0
        var padR = 0.0
        for (i in 0 until 4) {
            val f = chord[i]
            padL += sin(TWO_PI * f * t) * 0.13
            padR += sin(TWO_PI * (f * 1.002) * t + 0.4) * 0.13
        }
        padL *= breathe
        padR *= breathe

        val noteSlot = floor(t / 0.85).toInt()
        val noteFrac = (t / 0.85) - noteSlot
        val chimeFreq = chord[noteSlot and 3] * 2.0
        val chimeEnv = exp(-noteFrac * 3.2) * (1.0 - exp(-noteFrac * 40.0))
        val chime = (sin(TWO_PI * chimeFreq * t) + 0.25 * sin(TWO_PI * chimeFreq * 3.0 * t)) * chimeEnv * 0.16
        val cello = sin(TWO_PI * (chord[0] * 0.5) * t) * (0.5 + 0.5 * sin(TWO_PI * 0.12 * t)) * 0.18

        outL = padL + chime * 0.85 + cello
        outR = padR + chime + cello
    }

    private fun synthVelvetMidnight(t: Double) {
        val beatDur = 60.0 / 94.0
        val beatPos = t / beatDur
        val beatInBar = (floor(beatPos).toInt()) and 3
        val beatFrac = beatPos - floor(beatPos)
        val barIndex = (floor(beatPos / 4.0).toInt()) and 3
        val root = VELVET_ROOTS[barIndex]

        val kickHit = if (beatInBar == 0 || beatInBar == 2) {
            val kf = 52.0 + 70.0 * exp(-beatFrac * 20.0)
            sin(TWO_PI * kf * beatFrac * beatDur) * exp(-beatFrac * 9.0) * 0.40
        } else 0.0

        val snare = if (beatInBar == 1 || beatInBar == 3) {
            (sin(TWO_PI * 210.0 * t) * 0.4 + sin(TWO_PI * 3700.0 * t) * sin(TWO_PI * 5400.0 * t) * 0.6) *
                exp(-beatFrac * 15.0) * 0.18
        } else 0.0

        val tremolo = 0.82 + 0.18 * sin(TWO_PI * 4.2 * t)
        val chordEnv = exp(-((beatPos % 4.0) / 4.0) * 1.4)
        val rhodesL = (
            sin(TWO_PI * root * 2.0 * t) +
                0.7 * sin(TWO_PI * root * 2.5 * t) +
                0.6 * sin(TWO_PI * root * 3.0 * t) +
                0.4 * sin(TWO_PI * root * 4.5 * t)
            ) * 0.11 * tremolo * chordEnv
        val rhodesR = (
            sin(TWO_PI * root * 2.002 * t) +
                0.7 * sin(TWO_PI * root * 2.502 * t) +
                0.6 * sin(TWO_PI * root * 3.003 * t) +
                0.4 * sin(TWO_PI * root * 4.502 * t)
            ) * 0.11 * (1.64 - tremolo) * chordEnv

        val bass = sin(TWO_PI * root * t) * exp(-beatFrac * 3.0) * 0.25
        outL = kickHit + snare + rhodesL + bass
        outR = kickHit + snare + rhodesR + bass
    }

    private fun synthStarlightResonance(t: Double) {
        val beatDur = 60.0 / 108.0
        val beatPos = t / beatDur
        val beatFrac = beatPos - floor(beatPos)
        val barIndex = (floor(beatPos / 4.0).toInt()) and 3
        val root = STARLIGHT_ROOTS[barIndex]

        val pulseKick = sin(TWO_PI * (48.0 + 85.0 * exp(-beatFrac * 22.0)) * beatFrac * beatDur) *
            exp(-beatFrac * 8.0) * 0.36

        val stepIdx = (floor(beatPos * 2.0).toInt()) and 7
        val stepFrac = (beatPos * 2.0) - floor(beatPos * 2.0)
        val bellF = STARLIGHT_SCALE[stepIdx]
        val bell = (sin(TWO_PI * bellF * t) + 0.3 * sin(TWO_PI * bellF * 2.0 * t)) *
            exp(-stepFrac * 4.5) * 0.20

        val shimmer = sin(TWO_PI * 4800.0 * t) * (0.5 + 0.5 * sin(TWO_PI * 1.8 * t)) * 0.04
        val widePadL = (sin(TWO_PI * root * 2.0 * t) + sin(TWO_PI * root * 3.0 * t)) * 0.14
        val widePadR = (sin(TWO_PI * root * 2.003 * t) + sin(TWO_PI * root * 3.004 * t)) * 0.14

        outL = pulseKick + bell + widePadL + shimmer
        outR = pulseKick + bell * 0.9 + widePadR + shimmer
    }

    private fun buildWavHeader(): ByteArray {
        val bb = ByteBuffer.allocate(WAV_HEADER_SIZE).order(ByteOrder.LITTLE_ENDIAN)
        bb.put("RIFF".toByteArray(Charsets.US_ASCII))
        bb.putInt(36 + DATA_BYTES)
        bb.put("WAVE".toByteArray(Charsets.US_ASCII))
        bb.put("fmt ".toByteArray(Charsets.US_ASCII))
        bb.putInt(16)
        bb.putShort(1)
        bb.putShort(CHANNELS.toShort())
        bb.putInt(SAMPLE_RATE)
        bb.putInt(SAMPLE_RATE * FRAME_BYTES)
        bb.putShort(FRAME_BYTES.toShort())
        bb.putShort((BYTES_PER_SAMPLE * 8).toShort())
        bb.put("data".toByteArray(Charsets.US_ASCII))
        bb.putInt(DATA_BYTES)
        return bb.array()
    }
}
