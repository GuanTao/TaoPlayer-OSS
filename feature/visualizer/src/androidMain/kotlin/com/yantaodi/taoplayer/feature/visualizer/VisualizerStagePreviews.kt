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

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.tooling.preview.Preview
import com.yantaodi.taoplayer.core.audioanalysis.AudioAnalysisEngine
import com.yantaodi.taoplayer.core.model.AtmosphereConfig
import com.yantaodi.taoplayer.core.model.AudioFrameMetrics
import com.yantaodi.taoplayer.core.model.AudioTrack
import com.yantaodi.taoplayer.core.model.PlaybackSnapshot
import com.yantaodi.taoplayer.core.model.StorageConnectionState
import com.yantaodi.taoplayer.core.model.StorageSourceType
import com.yantaodi.taoplayer.core.model.StorageStatus

// Android Studio previews of the shared stage on three AAOS screen shapes
private val PREVIEW_METRICS = AudioFrameMetrics(
    subBass = 0.68f,
    bass = 0.74f,
    mid = 0.52f,
    treble = 0.44f,
    rmsEnergy = 0.62f,
    beatPulse = 0.80f,
    estimatedBpm = 118f
)

private fun samplePreviewUiState(): VisualizerUiState {
    val sampleTrack = AudioTrack(
        id = "preview_track_1",
        volumeId = "usb_fat32_01",
        sourceType = StorageSourceType.USB_HOST,
        relativePath = "/Lossless/Midnight_Autobahn.flac",
        uri = "tao-usb://usb_fat32_01/Lossless/Midnight_Autobahn.flac",
        title = "Midnight Autobahn (24-bit Master)",
        artist = "Tao Acoustic Lab",
        album = "Nocturne Drive",
        genre = "Electronic",
        durationMs = 264_000L,
        sampleRateHz = 96_000,
        bitDepth = 24,
        mimeType = "audio/flac"
    )
    return VisualizerUiState(
        playback = PlaybackSnapshot(
            currentTrack = sampleTrack,
            queue = listOf(sampleTrack),
            library = listOf(sampleTrack),
            currentIndex = 0,
            isPlaying = true,
            positionMs = 92_000L,
            durationMs = 264_000L
        ),
        storageStatus = StorageStatus(
            activeSource = StorageSourceType.USB_HOST,
            state = StorageConnectionState.READY,
            volumeId = "usb_fat32_01",
            volumeLabel = "TAO_MUSIC",
            fileSystem = "FAT32",
            indexedTrackCount = 428
        ),
        atmosphereConfig = AtmosphereConfig()
    )
}

@Preview(
    name = "AAOS Landscape 1280x720",
    widthDp = 1280,
    heightDp = 720,
    showBackground = true,
    backgroundColor = 0xFF04060D
)
@Composable
private fun VisualizerStageLandscapePreview() {
    MaterialTheme {
        VisualizerStageScreen(
            uiState = samplePreviewUiState(),
            metrics = { PREVIEW_METRICS },
            analysisEngine = remember { AudioAnalysisEngine() },
            onAction = {},
            onRequestLocalAudioPermission = {}
        )
    }
}

@Preview(
    name = "AAOS Ultrawide 1920x720",
    widthDp = 1920,
    heightDp = 720,
    showBackground = true,
    backgroundColor = 0xFF04060D
)
@Composable
private fun VisualizerStageUltrawidePreview() {
    MaterialTheme {
        VisualizerStageScreen(
            uiState = samplePreviewUiState(),
            metrics = { PREVIEW_METRICS },
            analysisEngine = remember { AudioAnalysisEngine() },
            onAction = {},
            onRequestLocalAudioPermission = {}
        )
    }
}

@Preview(
    name = "AAOS Portrait 768x1024",
    widthDp = 768,
    heightDp = 1024,
    showBackground = true,
    backgroundColor = 0xFF04060D
)
@Composable
private fun VisualizerStagePortraitPreview() {
    MaterialTheme {
        VisualizerStageScreen(
            uiState = samplePreviewUiState(),
            metrics = { PREVIEW_METRICS },
            analysisEngine = remember { AudioAnalysisEngine() },
            onAction = {},
            onRequestLocalAudioPermission = {}
        )
    }
}
