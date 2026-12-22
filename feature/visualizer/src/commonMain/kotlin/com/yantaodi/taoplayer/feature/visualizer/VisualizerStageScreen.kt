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

import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOn
import androidx.compose.material.icons.rounded.RepeatOneOn
import androidx.compose.material.icons.rounded.SdStorage
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.ShuffleOn
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Usb
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.onFocusEvent
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yantaodi.taoplayer.core.audioanalysis.AudioAnalysisEngine
import com.yantaodi.taoplayer.core.model.AtmosphereConfig
import com.yantaodi.taoplayer.core.model.AtmospherePreset
import com.yantaodi.taoplayer.core.model.AudioFrameMetrics
import com.yantaodi.taoplayer.core.model.AudioTrack
import com.yantaodi.taoplayer.core.model.LuxuryAmbientColors
import com.yantaodi.taoplayer.core.model.ParticleMode
import com.yantaodi.taoplayer.core.model.PerformanceTier
import com.yantaodi.taoplayer.core.model.PlaybackRepeatMode
import com.yantaodi.taoplayer.core.model.PlaybackSnapshot
import com.yantaodi.taoplayer.core.model.ReactivityLevel
import com.yantaodi.taoplayer.core.model.StorageConnectionState
import com.yantaodi.taoplayer.core.model.StorageSourceType
import com.yantaodi.taoplayer.core.model.StorageStatus
import com.yantaodi.taoplayer.core.model.VisualPalette
import kotlinx.coroutines.delay
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.backhandler.BackHandler
import androidx.compose.ui.graphics.ImageBitmap
import com.yantaodi.taoplayer.shared.foundation.TaoClock
import kotlin.math.abs

private enum class LibraryTab(val label: StringResource?) {
    /** The extension's tab ([StageExtension.libraryTab]), first when there is one; it names itself. */
    EXTENSION(null),
    ALL(Res.string.tab_all_tracks),
    FOLDERS(Res.string.tab_folders),
    STORAGE(Res.string.tab_storage)
}

/**
 * Pure UDF Composable for the Parked Visualizer Stage:
 * - State flows down via [uiState]
 * - Events flow up via [onAction] and [onRequestLocalAudioPermission]
 * - Real-time 60fps OpenGL rendering reads [analysisEngine] directly without Compose overhead
 */
@Composable
fun VisualizerStageScreen(
    uiState: VisualizerUiState,
    /** Lazily-read ~15Hz HUD metrics; must be backed by Compose State to stay observable. */
    metrics: () -> AudioFrameMetrics,
    analysisEngine: AudioAnalysisEngine,
    onAction: (VisualizerAction) -> Unit,
    onRequestLocalAudioPermission: () -> Unit,
    modifier: Modifier = Modifier,
    /** What a closed edition adds: HUD prefix, a drawer tab, palette sources, studio rows. */
    extension: StageExtension = StageExtension.NONE,
    paletteSources: PaletteSources = remember(extension) { PaletteSources(extension) }
) {
    val playback = uiState.playback
    val storageStatus = uiState.storageStatus
    val atmosphereConfig = uiState.atmosphereConfig

    var hudVisible by remember { mutableStateOf(true) }
    var libraryDrawerOpen by remember { mutableStateOf(false) }
    var libraryInitialTab by remember { mutableStateOf(LibraryTab.ALL) }
    var studioDrawerOpen by remember { mutableStateOf(false) }
    var licensesOpen by remember { mutableStateOf(false) }
    var lastInteractionMs by remember { mutableLongStateOf(TaoClock.nowMs()) }
    // Rotary / D-pad focus inside the overlay. The car rotary service moves focus through
    // accessibility actions, which reach no click handler, so without this the HUD would hide
    // (taking the focused control with it) while the driver is still turning the knob.
    var overlayFocused by remember { mutableStateOf(false) }
    val keyboardMode = LocalInputModeManager.current.inputMode == InputMode.Keyboard

    fun markInteraction() {
        lastInteractionMs = TaoClock.nowMs()
        hudVisible = true
    }

    // Back closes an open drawer first; only with no drawer open does it leave the visualizer
    @OptIn(ExperimentalComposeUiApi::class)
    BackHandler(enabled = libraryDrawerOpen || studioDrawerOpen || licensesOpen) {
        libraryDrawerOpen = false
        studioDrawerOpen = false
        licensesOpen = false
        markInteraction()
    }

    // Park-to-Drive: close any interactive drawer the moment UX restrictions engage, so it does not
    // reappear (or stay open) while driving.
    LaunchedEffect(uiState.isDrivingRestricted) {
        if (uiState.isDrivingRestricted) {
            libraryDrawerOpen = false
            studioDrawerOpen = false
            licensesOpen = false
        }
    }

    // Auto-hide HUD after 5.5s of pure listening when no drawer is open
    LaunchedEffect(lastInteractionMs, playback.isPlaying, libraryDrawerOpen, studioDrawerOpen, overlayFocused, keyboardMode) {
        if (playback.isPlaying && !libraryDrawerOpen && !studioDrawerOpen && !(overlayFocused && keyboardMode)) {
            delay(5500L)
            hudVisible = false
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color(0xFF04060D))
    ) {
        // Layer 1: Full-screen OpenGL ES 3.0 Liquid Aura + Quantum Pulse Particle Canvas
        // Automatically pauses GL + DSP when AAOS CarUxRestrictions indicates vehicle is driving
        if (!uiState.isDrivingRestricted) {
            StageRenderView(
                analysisEngine = analysisEngine,
                paletteSources = paletteSources,
                atmosphereConfig = atmosphereConfig,
                currentTrack = playback.currentTrack,
                extractedArtPalette = uiState.extractedArtPalette,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            DrivingSafetyShield(
                track = playback.currentTrack,
                isPlaying = playback.isPlaying
            )
        }

        // Layer 2: Gesture Surface (Tap to wake/hide HUD, horizontal swipe to skip, vertical swipe to cycle presets)
        var horizAccum by remember { mutableFloatStateOf(0f) }
        var vertAccum by remember { mutableFloatStateOf(0f) }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    detectTapGestures {
                        if (libraryDrawerOpen || studioDrawerOpen) {
                            libraryDrawerOpen = false
                            studioDrawerOpen = false
                            markInteraction()
                        } else {
                            hudVisible = !hudVisible
                            if (hudVisible) lastInteractionMs = TaoClock.nowMs()
                        }
                    }
                }
                .pointerInput(Unit) {
                    detectHorizontalDragGestures(
                        onDragStart = { horizAccum = 0f },
                        onHorizontalDrag = { _, dragAmount -> horizAccum += dragAmount },
                        onDragEnd = {
                            if (abs(horizAccum) > 120f) {
                                onAction(
                                    if (horizAccum < 0f) VisualizerAction.SkipNext
                                    else VisualizerAction.SkipPrevious
                                )
                                markInteraction()
                            }
                        }
                    )
                }
                .pointerInput(Unit) {
                    detectVerticalDragGestures(
                        onDragStart = { vertAccum = 0f },
                        onVerticalDrag = { _, dragAmount -> vertAccum += dragAmount },
                        onDragEnd = {
                            if (abs(vertAccum) > 120f) {
                                onAction(
                                    if (vertAccum < 0f) VisualizerAction.CycleNextPreset
                                    else VisualizerAction.CyclePreviousPreset
                                )
                                markInteraction()
                            }
                        }
                    )
                }
        )

        // Layer 3: Safe-Area Automotive Overlay (Top Telemetry Pill + Bottom Floating HUD)
        Box(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .padding(horizontal = 24.dp, vertical = 18.dp)
                .onFocusEvent { overlayFocused = it.hasFocus }
        ) {
            // Top subtle status pill + optional storage/playback diagnostic banner. Hidden while a
            // drawer is open: the drawers are translucent and the pills showed through their
            // headers (the storage drawer carries the same status anyway).
            AnimatedVisibility(
                visible = hudVisible && !libraryDrawerOpen && !studioDrawerOpen,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.align(Alignment.TopCenter)
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    TopAtmosphereBar(
                        preset = atmosphereConfig.preset,
                        metrics = metrics,
                        extension = extension,
                        storageStatus = storageStatus,
                        onOpenStorageDiagnostics = {
                            studioDrawerOpen = false
                            libraryInitialTab = LibraryTab.STORAGE
                            libraryDrawerOpen = true
                            markInteraction()
                        },
                        onCyclePreset = {
                            onAction(VisualizerAction.CycleNextPreset)
                            markInteraction()
                        }
                    )

                    val alertText = when {
                        storageStatus.state == StorageConnectionState.ERROR_UNSUPPORTED_FS ->
                            storageStatus.statusMessage ?: stringResource(Res.string.alert_unsupported_fs)
                        storageStatus.state == StorageConnectionState.PERMISSION_PENDING ->
                            stringResource(Res.string.alert_usb_permission)
                        playback.errorMessage != null -> playback.errorMessage
                        else -> null
                    }

                    if (alertText != null) {
                        Surface(
                            color = Color(0xCC451A03),
                            shape = RoundedCornerShape(14.dp),
                            border = BorderStroke(1.dp, Color(0xFFF59E0B).copy(alpha = 0.6f)),
                            modifier = Modifier.focusRing(RoundedCornerShape(14.dp)).clickable {
                                if (storageStatus.state == StorageConnectionState.PERMISSION_PENDING) {
                                    onAction(VisualizerAction.RequestUsbConnect)
                                } else {
                                    studioDrawerOpen = false
                                    libraryInitialTab = LibraryTab.STORAGE
                                    libraryDrawerOpen = true
                                }
                                markInteraction()
                            }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.WarningAmber,
                                    contentDescription = null,
                                    tint = Color(0xFFFBBF24),
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = alertText,
                                    color = Color(0xFFFEF3C7),
                                    fontSize = 13.sp,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }

            // Minimal Ambient Caption when HUD is auto-hidden
            AnimatedVisibility(
                visible = !hudVisible && playback.currentTrack != null,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.align(Alignment.BottomStart)
            ) {
                Column(
                    modifier = Modifier
                        .padding(bottom = 8.dp)
                        .background(Color.Black.copy(alpha = 0.28f), RoundedCornerShape(16.dp))
                        .padding(horizontal = 18.dp, vertical = 10.dp)
                ) {
                    Text(
                        text = playback.currentTrack?.displayTitle.orEmpty(),
                        color = Color.White.copy(alpha = 0.88f),
                        fontSize = 24.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "${playback.currentTrack?.displayArtist.orEmpty()} · ${stringResource(atmosphereConfig.preset.nameRes)}",
                        color = Color.White.copy(alpha = 0.60f),
                        fontSize = 18.sp,
                        maxLines = 1
                    )
                }
            }

            // Bottom Glassmorphic Floating Playback HUD (AAOS >= 76dp primary touch targets)
            AnimatedVisibility(
                visible = hudVisible && !uiState.isDrivingRestricted,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.align(Alignment.BottomCenter)
            ) {
                BottomPlaybackHud(
                    playback = playback,
                    beatPulse = { metrics().beatPulse },
                    currentArtwork = uiState.currentArtwork,
                    onTogglePlayPause = {
                        onAction(VisualizerAction.TogglePlayPause)
                        markInteraction()
                    },
                    onPrevious = {
                        onAction(VisualizerAction.SkipPrevious)
                        markInteraction()
                    },
                    onNext = {
                        onAction(VisualizerAction.SkipNext)
                        markInteraction()
                    },
                    onSeek = {
                        onAction(VisualizerAction.SeekTo(it))
                        markInteraction()
                    },
                    onToggleShuffle = {
                        onAction(VisualizerAction.ToggleShuffle)
                        markInteraction()
                    },
                    onCycleRepeat = {
                        onAction(VisualizerAction.CycleRepeat)
                        markInteraction()
                    },
                    onOpenLibrary = {
                        studioDrawerOpen = false
                        if (!libraryDrawerOpen) {
                            libraryInitialTab = LibraryTab.ALL
                        }
                        libraryDrawerOpen = !libraryDrawerOpen
                        markInteraction()
                    },
                    onOpenStudio = {
                        libraryDrawerOpen = false
                        studioDrawerOpen = !studioDrawerOpen
                        markInteraction()
                    }
                )
            }

            // Left Slide-in Quick Library & Storage Diagnostics Drawer
            AnimatedVisibility(
                visible = libraryDrawerOpen && !uiState.isDrivingRestricted,
                enter = slideInHorizontally(initialOffsetX = { -it }) + fadeIn(),
                exit = slideOutHorizontally(targetOffsetX = { -it }) + fadeOut(),
                modifier = Modifier.align(Alignment.CenterStart)
            ) {
                QuickLibraryDrawer(
                    tracks = playback.library,
                    currentTrackId = playback.currentTrack?.id,
                    extensionTab = extension.libraryTab,
                    onInteraction = ::markInteraction,
                    storageStatus = storageStatus,
                    hasLocalPermission = uiState.hasLocalAudioPermission,
                    initialTab = libraryInitialTab,
                    onSelectTrack = { track ->
                        onAction(VisualizerAction.PlayTrack(track.id))
                        markInteraction()
                    },
                    onPlayFolder = { folder ->
                        onAction(VisualizerAction.PlayFolder(folder))
                        markInteraction()
                    },
                    onRequestUsbConnect = {
                        onAction(VisualizerAction.RequestUsbConnect)
                        markInteraction()
                    },
                    onSwitchLocalStorage = {
                        if (uiState.hasLocalAudioPermission) {
                            onAction(VisualizerAction.SwitchToLocalStorage)
                        } else {
                            onRequestLocalAudioPermission()
                        }
                        markInteraction()
                    },
                    onSwitchDemo = {
                        onAction(VisualizerAction.SwitchToDemo)
                        markInteraction()
                    },
                    onRescanStorage = {
                        onAction(VisualizerAction.RescanStorage)
                        markInteraction()
                    },
                    onClose = {
                        libraryDrawerOpen = false
                        markInteraction()
                    }
                )
            }

            // Right Slide-in Atmosphere Studio Drawer (Live Real-Time Preview)
            AnimatedVisibility(
                visible = studioDrawerOpen && !uiState.isDrivingRestricted,
                enter = slideInHorizontally(initialOffsetX = { it }) + fadeIn(),
                exit = slideOutHorizontally(targetOffsetX = { it }) + fadeOut(),
                modifier = Modifier.align(Alignment.CenterEnd)
            ) {
                AtmosphereStudioDrawer(
                    config = atmosphereConfig,
                    extension = extension,
                    paletteSources = paletteSources,
                    onInteraction = ::markInteraction,
                    onSelectPreset = { preset ->
                        onAction(VisualizerAction.SelectPreset(preset))
                        markInteraction()
                    },
                    onSelectPaletteSource = { id ->
                        onAction(VisualizerAction.SetPaletteSource(id))
                        markInteraction()
                    },
                    onSelectCabinColor = { idx ->
                        onAction(VisualizerAction.SetCabinColorIndex(idx))
                        markInteraction()
                    },
                    onSelectParticleMode = { mode ->
                        onAction(VisualizerAction.SetParticleMode(mode))
                        markInteraction()
                    },
                    onSelectReactivity = { level ->
                        onAction(VisualizerAction.SetReactivity(level))
                        markInteraction()
                    },
                    onSelectPerfTier = { tier ->
                        onAction(VisualizerAction.SetPerformanceTier(tier))
                        markInteraction()
                    },
                    onOpenLicenses = {
                        studioDrawerOpen = false
                        licensesOpen = true
                    },
                    onClose = {
                        studioDrawerOpen = false
                        markInteraction()
                    }
                )
            }
        }

        // Layer 4: open source licenses, above everything (parked only)
        if (licensesOpen && !uiState.isDrivingRestricted) {
            OpenSourceLicensesOverlay(
                onClose = {
                    licensesOpen = false
                    markInteraction()
                }
            )
        }
    }
}

@Composable
private fun DrivingSafetyShield(
    track: AudioTrack?,
    isPlaying: Boolean
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF05070E))
            .safeDrawingPadding()
            .padding(32.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.GraphicEq,
                contentDescription = null,
                tint = Color(0xFF38BDF8),
                modifier = Modifier.size(48.dp)
            )
            Text(
                text = stringResource(Res.string.driving_shield_title),
                color = Color.White,
                fontSize = 28.sp,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = if (isPlaying && track != null) {
                    stringResource(Res.string.driving_shield_playing, track.displayTitle, track.displayArtist)
                } else {
                    stringResource(Res.string.driving_shield_idle)
                },
                color = Color.White.copy(alpha = 0.72f),
                fontSize = 20.sp
            )
        }
    }
}


@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TopAtmosphereBar(
    preset: AtmospherePreset,
    metrics: () -> AudioFrameMetrics,
    extension: StageExtension,
    storageStatus: StorageStatus,
    onOpenStorageDiagnostics: () -> Unit,
    onCyclePreset: () -> Unit
) {
    // Recomposes only when the integer BPM (or the extension's prefix) changes, not on every 15Hz
    // metrics frame. Open stage: "BPM" only; the closed edition puts the mood in front (§8.1).
    val bpm by remember(metrics) { derivedStateOf { metrics().estimatedBpm.toInt() } }
    val prefix = extension.hudPrefix(metrics)
    val hudLabel = if (prefix != null) "$prefix · $bpm BPM" else "$bpm BPM"

    val statusDotColor = when (storageStatus.state) {
        StorageConnectionState.READY -> Color(0xFF34D399)
        StorageConnectionState.READY_SCANNING,
        StorageConnectionState.MOUNTING -> Color(0xFF38BDF8)
        StorageConnectionState.PERMISSION_PENDING -> Color(0xFFFBBF24)
        StorageConnectionState.ERROR_UNSUPPORTED_FS,
        StorageConnectionState.ERROR_IO,
        StorageConnectionState.DETACHED -> Color(0xFFF87171)
    }

    FlowRow(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // Brand + Storage Source Pill (tappable -> Storage Diagnostics)
        Surface(
            color = Color(0x660A1020),
            shape = RoundedCornerShape(999.dp),
            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.16f)),
            modifier = Modifier.focusRing(RoundedCornerShape(999.dp)).clickable(onClick = onOpenStorageDiagnostics)
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .clip(CircleShape)
                        .background(statusDotColor)
                )
                Spacer(Modifier.width(8.dp))
                Icon(
                    imageVector = when (storageStatus.activeSource) {
                        StorageSourceType.USB_HOST -> Icons.Rounded.Usb
                        StorageSourceType.LOCAL_MEDIA_STORE -> Icons.Rounded.SdStorage
                        StorageSourceType.BUILT_IN_DEMO -> Icons.Rounded.GraphicEq
                    },
                    contentDescription = stringResource(Res.string.cd_storage_status),
                    tint = Color(0xFF67E8F9),
                    modifier = Modifier.size(22.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "TaoPlayer · ${storageStatus.volumeLabel}",
                    color = Color.White,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        // Preset quick switcher + live HUD pill (BPM, the extension's prefix)
        Surface(
            color = Color(0x660A1020),
            shape = RoundedCornerShape(999.dp),
            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.18f)),
            modifier = Modifier.focusRing(RoundedCornerShape(999.dp)).clickable(onClick = onCyclePreset)
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Rounded.AutoAwesome,
                    contentDescription = stringResource(Res.string.cd_cycle_preset),
                    tint = Color(0xFFFDE047),
                    modifier = Modifier.size(22.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "${stringResource(preset.nameRes)} · $hudLabel",
                    color = Color.White,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
private fun BottomPlaybackHud(
    playback: PlaybackSnapshot,
    beatPulse: () -> Float,
    currentArtwork: ImageBitmap?,
    onTogglePlayPause: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onSeek: (Long) -> Unit,
    onToggleShuffle: () -> Unit,
    onCycleRepeat: () -> Unit,
    onOpenLibrary: () -> Unit,
    onOpenStudio: () -> Unit
) {
    val track = playback.currentTrack
    val durationKnown = playback.durationMs > 0L
    val duration = playback.durationMs.coerceAtLeast(1L)
    var draggingPos by remember { mutableStateOf<Float?>(null) }
    val sliderPos = draggingPos ?: (playback.positionMs.toFloat() / duration.toFloat()).coerceIn(0f, 1f)

    Surface(
        color = Color(0x8A080D1B),
        shape = RoundedCornerShape(28.dp),
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.16f)),
        // Cap first: after fillMaxWidth the width is already fixed, and widthIn would be ignored
        // (on an ultrawide screen the HUD spanned the whole width, info and controls far apart)
        modifier = Modifier
            .widthIn(max = 1240.dp)
            .fillMaxWidth()
    ) {
        BoxWithConstraints(
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 14.dp)
        ) {
            // The wide row holds info + shuffle / transport / repeat + library / studio; below this
            // the title would be squeezed to nothing, so use the two-row layout instead
            val isWide = maxWidth >= 900.dp
            // The two-row layout is sized for a 420dp wide HUD; on narrower ones (a phone in
            // portrait: about 310dp on a 402pt iPhone) it shrinks with the width, else the five
            // transport buttons overflow their row and the title is squeezed to nothing
            val u = (maxWidth / 420.dp).coerceIn(0.65f, 1f)
            val accent = Color(track?.accentColorHex ?: 0xFF00D2FF)
            val secondary = Color(track?.secondaryColorHex ?: 0xFF7B2CBF)

            Column(modifier = Modifier.fillMaxWidth()) {
                // Seek bar & timestamps
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = formatTimeMs((sliderPos * duration).toLong()),
                        color = Color.White.copy(alpha = 0.78f),
                        fontSize = 18.sp,
                        modifier = Modifier.width(64.dp)
                    )
                    Slider(
                        value = sliderPos,
                        // USB tracks have no indexed duration until the player prepares them;
                        // seeking against a placeholder 1ms duration would jump to 0.
                        enabled = durationKnown,
                        onValueChange = { draggingPos = it },
                        onValueChangeFinished = {
                            draggingPos?.let { onSeek((it * duration).toLong()) }
                            draggingPos = null
                        },
                        colors = SliderDefaults.colors(
                            thumbColor = Color.White,
                            activeTrackColor = Color(0xFF38BDF8),
                            inactiveTrackColor = Color.White.copy(alpha = 0.22f)
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .focusRing(RoundedCornerShape(12.dp))
                    )
                    Text(
                        text = if (durationKnown) formatTimeMs(duration) else "--:--",
                        color = Color.White.copy(alpha = 0.78f),
                        fontSize = 18.sp,
                        modifier = Modifier.width(64.dp)
                    )
                }

                Spacer(Modifier.height(6.dp))

                if (isWide) {
                    // Wide / Landscape Car Screen: Single sleek horizontal row
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.weight(1f)
                        ) {
                            TrackArtworkThumbnail(
                                artwork = currentArtwork,
                                accent = accent,
                                secondary = secondary,
                                sizeDp = 76,
                                cornerDp = 16
                            )
                            Spacer(Modifier.width(14.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = track?.displayTitle ?: stringResource(Res.string.no_track),
                                    color = Color.White,
                                    fontSize = 26.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Spacer(Modifier.height(2.dp))
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = track?.displayArtist ?: "TaoPlayer",
                                        color = Color.White.copy(alpha = 0.76f),
                                        fontSize = 20.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false)
                                    )
                                    if (track != null) {
                                        Spacer(Modifier.width(10.dp))
                                        Surface(
                                            color = Color.White.copy(alpha = 0.12f),
                                            shape = RoundedCornerShape(8.dp)
                                        ) {
                                            Text(
                                                text = track.formatBadge,
                                                color = Color(0xFF7DD3FC),
                                                fontSize = 15.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        Spacer(Modifier.width(16.dp))

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            ShuffleButton(playback.shuffleEnabled, sizeDp = 64, onClick = onToggleShuffle)
                            IconButton(
                                onClick = onPrevious,
                                modifier = Modifier
                                    .focusRing(CircleShape)
                                    .size(80.dp)
                                    .clip(CircleShape)
                                    .background(Color.White.copy(alpha = 0.10f))
                            ) {
                                Icon(Icons.Rounded.SkipPrevious, stringResource(Res.string.cd_previous), tint = Color.White, modifier = Modifier.size(42.dp))
                            }
                            IconButton(
                                onClick = onTogglePlayPause,
                                modifier = Modifier
                                    .focusRing(CircleShape)
                                    .size(96.dp)
                                    .clip(CircleShape)
                                    .background(Color.White)
                                    .beatPulseRing(beatPulse)
                            ) {
                                Icon(
                                    imageVector = if (playback.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                    contentDescription = stringResource(if (playback.isPlaying) Res.string.cd_pause else Res.string.cd_play),
                                    tint = Color(0xFF060B17),
                                    modifier = Modifier.size(50.dp)
                                )
                            }
                            IconButton(
                                onClick = onNext,
                                modifier = Modifier
                                    .focusRing(CircleShape)
                                    .size(80.dp)
                                    .clip(CircleShape)
                                    .background(Color.White.copy(alpha = 0.10f))
                            ) {
                                Icon(Icons.Rounded.SkipNext, stringResource(Res.string.cd_next), tint = Color.White, modifier = Modifier.size(42.dp))
                            }
                            RepeatButton(playback.repeatMode, sizeDp = 64, onClick = onCycleRepeat)
                        }

                        Spacer(Modifier.width(16.dp))

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            IconButton(
                                onClick = onOpenLibrary,
                                modifier = Modifier
                                    .focusRing(RoundedCornerShape(18.dp))
                                    .size(76.dp)
                                    .clip(RoundedCornerShape(18.dp))
                                    .background(Color.White.copy(alpha = 0.11f))
                            ) {
                                Icon(Icons.AutoMirrored.Rounded.QueueMusic, stringResource(Res.string.library_title), tint = Color.White, modifier = Modifier.size(36.dp))
                            }
                            IconButton(
                                onClick = onOpenStudio,
                                modifier = Modifier
                                    .focusRing(RoundedCornerShape(18.dp))
                                    .size(76.dp)
                                    .clip(RoundedCornerShape(18.dp))
                                    .background(Color(0xFF0EA5E9).copy(alpha = 0.30f))
                                    .border(1.dp, Color(0xFF38BDF8).copy(alpha = 0.55f), RoundedCornerShape(18.dp))
                            ) {
                                Icon(Icons.Rounded.Tune, stringResource(Res.string.studio_title), tint = Color.White, modifier = Modifier.size(36.dp))
                            }
                        }
                    }
                } else {
                    // Portrait / Compact Car Screen: 2-row spacious adaptive layout, scaled by u
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TrackArtworkThumbnail(
                            artwork = currentArtwork,
                            accent = accent,
                            secondary = secondary,
                            sizeDp = (64 * u).toInt(),
                            cornerDp = 14
                        )
                        Spacer(Modifier.width(12.dp * u))
                        Column(modifier = Modifier.weight(1f)) {
                            // On a phone in portrait the title column is only about 130dp wide
                            // next to the artwork and the shuffle / repeat buttons: one line cut
                            // even "No track selected" short, so narrow HUDs give it two lines
                            val narrow = u < 1f
                            val titleSize = 24 * u.coerceAtLeast(if (narrow) 0.75f else 0.85f)
                            Text(
                                text = track?.displayTitle ?: stringResource(Res.string.no_track),
                                color = Color.White,
                                fontSize = titleSize.sp,
                                lineHeight = (titleSize * 1.15f).sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = if (narrow) 2 else 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "${track?.displayArtist ?: "TaoPlayer"} · ${track?.formatBadge.orEmpty()}",
                                color = Color.White.copy(alpha = 0.72f),
                                fontSize = (18 * u.coerceAtLeast(0.85f)).sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Spacer(Modifier.width(8.dp * u))
                        ShuffleButton(playback.shuffleEnabled, sizeDp = (60 * u).toInt(), onClick = onToggleShuffle)
                        Spacer(Modifier.width(8.dp * u))
                        RepeatButton(playback.repeatMode, sizeDp = (60 * u).toInt(), onClick = onCycleRepeat)
                    }

                    Spacer(Modifier.height(14.dp * u))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceEvenly
                    ) {
                        IconButton(
                            onClick = onOpenLibrary,
                            modifier = Modifier
                                .focusRing(RoundedCornerShape(16.dp))
                                .size(68.dp * u)
                                .clip(RoundedCornerShape(16.dp))
                                .background(Color.White.copy(alpha = 0.10f))
                        ) {
                            Icon(Icons.AutoMirrored.Rounded.QueueMusic, stringResource(Res.string.cd_library), tint = Color.White, modifier = Modifier.size(32.dp * u))
                        }
                        IconButton(
                            onClick = onPrevious,
                            modifier = Modifier
                                .focusRing(CircleShape)
                                .size(76.dp * u)
                                .clip(CircleShape)
                                .background(Color.White.copy(alpha = 0.10f))
                        ) {
                            Icon(Icons.Rounded.SkipPrevious, stringResource(Res.string.cd_previous), tint = Color.White, modifier = Modifier.size(38.dp * u))
                        }
                        IconButton(
                            onClick = onTogglePlayPause,
                            modifier = Modifier
                                .focusRing(CircleShape)
                                .size(88.dp * u)
                                .clip(CircleShape)
                                .background(Color.White)
                                .beatPulseRing(beatPulse)
                        ) {
                            Icon(
                                imageVector = if (playback.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                contentDescription = stringResource(if (playback.isPlaying) Res.string.cd_pause else Res.string.cd_play),
                                tint = Color(0xFF060B17),
                                modifier = Modifier.size(46.dp * u)
                            )
                        }
                        IconButton(
                            onClick = onNext,
                            modifier = Modifier
                                .focusRing(CircleShape)
                                .size(76.dp * u)
                                .clip(CircleShape)
                                .background(Color.White.copy(alpha = 0.10f))
                        ) {
                            Icon(Icons.Rounded.SkipNext, stringResource(Res.string.cd_next), tint = Color.White, modifier = Modifier.size(38.dp * u))
                        }
                        IconButton(
                            onClick = onOpenStudio,
                            modifier = Modifier
                                .focusRing(RoundedCornerShape(16.dp))
                                .size(68.dp * u)
                                .clip(RoundedCornerShape(16.dp))
                                .background(Color(0xFF0EA5E9).copy(alpha = 0.30f))
                                .border(1.dp, Color(0xFF38BDF8).copy(alpha = 0.55f), RoundedCornerShape(16.dp))
                        ) {
                            Icon(Icons.Rounded.Tune, stringResource(Res.string.studio_title), tint = Color.White, modifier = Modifier.size(32.dp * u))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ShuffleButton(enabled: Boolean, sizeDp: Int, onClick: () -> Unit) {
    PlaybackModeButton(
        icon = if (enabled) Icons.Rounded.ShuffleOn else Icons.Rounded.Shuffle,
        // Same wording as the session's media center buttons (PlaybackModeButtons in platform:android-media)
        contentDescription = stringResource(if (enabled) Res.string.mode_shuffle_on else Res.string.mode_shuffle_off),
        active = enabled,
        sizeDp = sizeDp,
        onClick = onClick
    )
}

@Composable
private fun RepeatButton(mode: PlaybackRepeatMode, sizeDp: Int, onClick: () -> Unit) {
    PlaybackModeButton(
        icon = when (mode) {
            PlaybackRepeatMode.ALL -> Icons.Rounded.RepeatOn
            PlaybackRepeatMode.ONE -> Icons.Rounded.RepeatOneOn
            PlaybackRepeatMode.OFF -> Icons.Rounded.Repeat
        },
        contentDescription = stringResource(
            when (mode) {
                PlaybackRepeatMode.ALL -> Res.string.mode_repeat_all
                PlaybackRepeatMode.ONE -> Res.string.mode_repeat_one
                PlaybackRepeatMode.OFF -> Res.string.mode_repeat_off
            }
        ),
        active = mode != PlaybackRepeatMode.OFF,
        sizeDp = sizeDp,
        onClick = onClick
    )
}

/** Secondary HUD toggle: lit (accent) while its mode is on, dimmed while off. */
@Composable
private fun PlaybackModeButton(
    icon: ImageVector,
    contentDescription: String,
    active: Boolean,
    sizeDp: Int,
    onClick: () -> Unit
) {
    IconButton(
        onClick = onClick,
        modifier = Modifier
            .focusRing(CircleShape)
            .size(sizeDp.dp)
            .clip(CircleShape)
            .background(if (active) Color(0xFF0EA5E9).copy(alpha = 0.28f) else Color.White.copy(alpha = 0.06f))
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = if (active) Color(0xFF7DD3FC) else Color.White.copy(alpha = 0.6f),
            modifier = Modifier.size((sizeDp / 2).dp)
        )
    }
}

@Composable
private fun TrackArtworkThumbnail(
    artwork: ImageBitmap?,
    accent: Color,
    secondary: Color,
    sizeDp: Int,
    cornerDp: Int
) {
    val shape = RoundedCornerShape(cornerDp.dp)
    Box(
        modifier = Modifier
            .size(sizeDp.dp)
            .clip(shape)
            .background(Brush.linearGradient(listOf(accent, secondary)))
            .border(1.dp, Color.White.copy(alpha = 0.30f), shape),
        contentAlignment = Alignment.Center
    ) {
        if (artwork != null) {
            Image(
                bitmap = artwork,
                contentDescription = stringResource(Res.string.cd_cover),
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            Icon(
                imageVector = Icons.Rounded.MusicNote,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size((sizeDp / 2).dp)
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun QuickLibraryDrawer(
    tracks: List<AudioTrack>,
    currentTrackId: String?,
    extensionTab: StageLibraryTab?,
    onInteraction: () -> Unit,
    storageStatus: StorageStatus,
    hasLocalPermission: Boolean,
    initialTab: LibraryTab,
    onSelectTrack: (AudioTrack) -> Unit,
    onPlayFolder: (String) -> Unit,
    onRequestUsbConnect: () -> Unit,
    onSwitchLocalStorage: () -> Unit,
    onSwitchDemo: () -> Unit,
    onRescanStorage: () -> Unit,
    onClose: () -> Unit
) {
    var activeTab by remember(initialTab) { mutableStateOf(initialTab) }

    Surface(
        color = Color(0xDE070C18),
        shape = RoundedCornerShape(24.dp),
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.16f)),
        modifier = Modifier
            .fillMaxHeight()
            .widthIn(min = 320.dp, max = 480.dp)
    ) {
        Column(modifier = Modifier.padding(20.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(Res.string.library_title),
                    color = Color.White,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold
                )
                IconButton(onClick = onClose, modifier = Modifier.focusRing(CircleShape).size(52.dp)) {
                    Icon(Icons.Rounded.Close, contentDescription = stringResource(Res.string.cd_close), tint = Color.White)
                }
            }

            Spacer(Modifier.height(10.dp))

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (extensionTab != null) {
                    StudioChip(
                        text = extensionTab.title(),
                        selected = activeTab == LibraryTab.EXTENSION
                    ) { activeTab = LibraryTab.EXTENSION }
                }
                StudioChip(
                    text = "${stringResource(LibraryTab.ALL.label!!)} (${tracks.size})",
                    selected = activeTab == LibraryTab.ALL
                ) { activeTab = LibraryTab.ALL }
                StudioChip(
                    text = stringResource(LibraryTab.FOLDERS.label!!),
                    selected = activeTab == LibraryTab.FOLDERS
                ) { activeTab = LibraryTab.FOLDERS }
                StudioChip(
                    text = stringResource(LibraryTab.STORAGE.label!!),
                    selected = activeTab == LibraryTab.STORAGE
                ) { activeTab = LibraryTab.STORAGE }
            }

            Spacer(Modifier.height(14.dp))

            when (activeTab) {
                LibraryTab.EXTENSION -> {
                    extensionTab?.Content(onInteraction)
                }

                LibraryTab.ALL -> {
                    LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        contentPadding = PaddingValues(bottom = 16.dp)
                    ) {
                        items(tracks, key = { it.id }) { track ->
                            val active = track.id == currentTrackId
                            Surface(
                                color = if (active) Color(0xFF0EA5E9).copy(alpha = 0.26f) else Color.White.copy(alpha = 0.06f),
                                shape = RoundedCornerShape(16.dp),
                                border = if (active) BorderStroke(1.dp, Color(0xFF38BDF8)) else null,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .focusRing(RoundedCornerShape(16.dp), inside = true)
                                    .clickable { onSelectTrack(track) }
                            ) {
                                Column(modifier = Modifier.padding(16.dp)) {
                                    Text(
                                        text = track.displayTitle,
                                        color = Color.White,
                                        fontSize = 20.sp,
                                        fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Spacer(Modifier.height(4.dp))
                                    Text(
                                        text = "${track.displayArtist} · ${track.genre?.trim()?.ifEmpty { null } ?: track.formatBadge}",
                                        color = Color.White.copy(alpha = 0.68f),
                                        fontSize = 17.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }

                LibraryTab.FOLDERS -> {
                    val grouped = remember(tracks) { tracks.groupBy { it.folderPath } }
                    LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        contentPadding = PaddingValues(bottom = 16.dp)
                    ) {
                        grouped.forEach { (folder, folderTracks) ->
                            item(key = "folder_$folder") {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = 6.dp, bottom = 2.dp)
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Folder,
                                            contentDescription = null,
                                            tint = Color(0xFFFBBF24),
                                            modifier = Modifier.size(20.dp)
                                        )
                                        Spacer(Modifier.width(8.dp))
                                        Text(
                                            text = "$folder (${folderTracks.size})",
                                            color = Color(0xFFFDE68A),
                                            fontSize = 18.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    Surface(
                                        color = Color(0xFF0EA5E9).copy(alpha = 0.25f),
                                        shape = RoundedCornerShape(10.dp),
                                        modifier = Modifier.focusRing(RoundedCornerShape(10.dp), inside = true).clickable { onPlayFolder(folder) }
                                    ) {
                                        Text(
                                            text = stringResource(Res.string.play_folder),
                                            color = Color(0xFF7DD3FC),
                                            fontSize = 15.sp,
                                            fontWeight = FontWeight.Medium,
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                        )
                                    }
                                }
                            }
                            items(folderTracks, key = { "f_${it.id}" }) { track ->
                                val active = track.id == currentTrackId
                                Surface(
                                    color = if (active) Color(0xFF0EA5E9).copy(alpha = 0.26f) else Color.White.copy(alpha = 0.05f),
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .focusRing(RoundedCornerShape(14.dp), inside = true)
                                        .clickable { onSelectTrack(track) }
                                ) {
                                    Text(
                                        text = track.displayTitle,
                                        color = Color.White,
                                        fontSize = 19.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                LibraryTab.STORAGE -> {
                    StorageDiagnosticsPane(
                        status = storageStatus,
                        hasLocalPermission = hasLocalPermission,
                        onRequestUsbConnect = onRequestUsbConnect,
                        onSwitchLocalStorage = onSwitchLocalStorage,
                        onSwitchDemo = onSwitchDemo,
                        onRescanStorage = onRescanStorage
                    )
                }
            }
        }
    }
}

@Composable
private fun StorageDiagnosticsPane(
    status: StorageStatus,
    hasLocalPermission: Boolean,
    onRequestUsbConnect: () -> Unit,
    onSwitchLocalStorage: () -> Unit,
    onSwitchDemo: () -> Unit,
    onRescanStorage: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // FSM Status Overview Card
        Surface(
            color = Color.White.copy(alpha = 0.06f),
            shape = RoundedCornerShape(16.dp),
            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.14f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = status.volumeLabel,
                        color = Color.White,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Surface(
                        color = Color(0xFF0EA5E9).copy(alpha = 0.25f),
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Text(
                            text = status.fileSystem,
                            color = Color(0xFF7DD3FC),
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                }
                Text(
                    text = stringResource(Res.string.storage_state_label, stringResource(status.state.nameRes)),
                    color = Color(0xFF67E8F9),
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    text = pluralStringResource(Res.plurals.storage_indexed_count, status.indexedTrackCount, status.indexedTrackCount) +
                        if (status.skippedBadFileCount > 0) " · " + stringResource(Res.string.storage_skipped_count, status.skippedBadFileCount) else "",
                    color = Color.White.copy(alpha = 0.78f),
                    fontSize = 16.sp
                )
                if (!status.statusMessage.isNullOrBlank()) {
                    Text(
                        text = status.statusMessage.orEmpty(),
                        color = Color.White.copy(alpha = 0.65f),
                        fontSize = 16.sp
                    )
                }
            }
        }

        // exFAT / Unsupported FS Diagnostic Guidance Card
        if (!status.formatGuidance.isNullOrBlank()) {
            Surface(
                color = Color(0x66451A03),
                shape = RoundedCornerShape(16.dp),
                border = BorderStroke(1.dp, Color(0xFFF59E0B).copy(alpha = 0.55f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Rounded.WarningAmber,
                            contentDescription = null,
                            tint = Color(0xFFFBBF24),
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = stringResource(Res.string.fs_guidance_title),
                            color = Color(0xFFFDE68A),
                            fontSize = 17.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    Text(
                        text = status.formatGuidance.orEmpty(),
                        color = Color(0xFFFEF3C7).copy(alpha = 0.90f),
                        fontSize = 16.sp,
                        lineHeight = 23.sp
                    )
                }
            }
        }

        StudioSectionTitle(stringResource(Res.string.section_sources))

        StorageActionCard(
            icon = Icons.Rounded.Usb,
            title = stringResource(Res.string.action_usb_title),
            subtitle = stringResource(Res.string.action_usb_subtitle),
            active = status.activeSource == StorageSourceType.USB_HOST,
            onClick = onRequestUsbConnect
        )

        StorageActionCard(
            icon = Icons.Rounded.SdStorage,
            title = stringResource(if (hasLocalPermission) Res.string.action_local_title else Res.string.action_local_title_grant),
            subtitle = if (hasLocalPermission) {
                stringResource(Res.string.action_local_subtitle)
            } else {
                stringResource(Res.string.action_local_subtitle_no_permission)
            },
            warning = !hasLocalPermission,
            active = status.activeSource == StorageSourceType.LOCAL_MEDIA_STORE,
            onClick = onSwitchLocalStorage
        )

        StorageActionCard(
            icon = Icons.Rounded.GraphicEq,
            title = stringResource(Res.string.action_demo_title),
            subtitle = stringResource(Res.string.action_demo_subtitle),
            active = status.activeSource == StorageSourceType.BUILT_IN_DEMO,
            onClick = onSwitchDemo
        )

        StorageActionCard(
            icon = Icons.Rounded.Refresh,
            title = stringResource(Res.string.action_rescan_title),
            subtitle = stringResource(Res.string.action_rescan_subtitle),
            active = false,
            onClick = onRescanStorage
        )

        Spacer(Modifier.height(12.dp))
    }
}

/** A tappable row with an icon, title and subtitle (also for extensions' drawer tabs). */
@Composable
fun StorageActionCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    active: Boolean,
    onClick: () -> Unit,
    warning: Boolean = false
) {
    Surface(
        color = if (active) Color(0xFF0EA5E9).copy(alpha = 0.25f) else Color.White.copy(alpha = 0.06f),
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(
            width = if (active) 1.5.dp else 1.dp,
            color = if (active) Color(0xFF38BDF8) else Color.White.copy(alpha = 0.12f)
        ),
        modifier = Modifier
            .fillMaxWidth()
            .focusRing(RoundedCornerShape(16.dp), inside = true)
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color.White.copy(alpha = 0.10f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = if (active) Color(0xFF7DD3FC) else Color.White,
                    modifier = Modifier.size(22.dp)
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    color = Color.White,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    color = if (warning) Color(0xFFFCD34D) else Color.White.copy(alpha = 0.66f),
                    fontSize = 15.sp,
                    lineHeight = 20.sp
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AtmosphereStudioDrawer(
    config: AtmosphereConfig,
    extension: StageExtension,
    paletteSources: PaletteSources,
    onInteraction: () -> Unit,
    onSelectPreset: (AtmospherePreset) -> Unit,
    onSelectPaletteSource: (String) -> Unit,
    onSelectCabinColor: (Int) -> Unit,
    onSelectParticleMode: (ParticleMode) -> Unit,
    onSelectReactivity: (ReactivityLevel) -> Unit,
    onSelectPerfTier: (PerformanceTier) -> Unit,
    onOpenLicenses: () -> Unit,
    onClose: () -> Unit
) {
    Surface(
        color = Color(0xDE070C18),
        shape = RoundedCornerShape(24.dp),
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.18f)),
        modifier = Modifier
            .fillMaxHeight()
            .widthIn(min = 340.dp, max = 480.dp)
    ) {
        Column(
            modifier = Modifier
                .padding(20.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(Res.string.studio_title),
                    color = Color.White,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold
                )
                IconButton(onClick = onClose, modifier = Modifier.focusRing(CircleShape).size(52.dp)) {
                    Icon(Icons.Rounded.Close, contentDescription = stringResource(Res.string.cd_close), tint = Color.White)
                }
            }

            // 1. 4 Signature Presets
            StudioSectionTitle(stringResource(Res.string.section_presets))
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                AtmospherePreset.entries.forEach { preset ->
                    val selected = config.preset == preset
                    Surface(
                        color = if (selected) Color(0xFF0EA5E9).copy(alpha = 0.25f) else Color.White.copy(alpha = 0.06f),
                        shape = RoundedCornerShape(16.dp),
                        border = BorderStroke(
                            width = if (selected) 1.5.dp else 1.dp,
                            color = if (selected) Color(0xFF38BDF8) else Color.White.copy(alpha = 0.10f)
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusRing(RoundedCornerShape(16.dp), inside = true)
                            .clickable { onSelectPreset(preset) }
                    ) {
                        Column(modifier = Modifier.padding(14.dp)) {
                            Text(
                                text = stringResource(preset.nameRes),
                                color = Color.White,
                                fontSize = 20.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = stringResource(preset.subtitleRes),
                                color = Color.White.copy(alpha = 0.68f),
                                fontSize = 16.sp
                            )
                        }
                    }
                }
                extension.StudioPresetExtras(onInteraction)
            }

            // 2. Color Strategy
            StudioSectionTitle(stringResource(Res.string.section_color_source))
            val selectedSource = paletteSources.resolve(config.paletteSource)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                paletteSources.all.forEach { source ->
                    StudioChip(
                        text = source.label(),
                        selected = selectedSource === source,
                        onClick = { onSelectPaletteSource(source.id) }
                    )
                }
            }

            // Luxury Cabin Ambient Color Swatches
            if (selectedSource.id == OpenPaletteSources.CABIN_AMBIENT) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    LuxuryAmbientColors.options.forEachIndexed { idx, option ->
                        val selected = config.selectedCabinColorIndex == idx
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .clip(CircleShape)
                                .background(
                                    Brush.linearGradient(
                                        listOf(Color(option.primaryHex), Color(option.secondaryHex))
                                    )
                                )
                                .border(
                                    width = if (selected) 3.dp else 1.dp,
                                    color = if (selected) Color.White else Color.White.copy(alpha = 0.3f),
                                    shape = CircleShape
                                )
                                .focusRing(CircleShape, inside = true)
                                .clickable { onSelectCabinColor(idx) }
                        )
                    }
                }
            }

            // 3. Particle Geometry Mode
            StudioSectionTitle(stringResource(Res.string.section_particles))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                ParticleMode.entries.forEach { mode ->
                    StudioChip(
                        text = stringResource(mode.nameRes),
                        selected = config.particleMode == mode,
                        onClick = { onSelectParticleMode(mode) }
                    )
                }
            }

            // 4. Reactivity Sensitivity
            StudioSectionTitle(stringResource(Res.string.section_reactivity))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                ReactivityLevel.entries.forEach { level ->
                    StudioChip(
                        text = stringResource(level.nameRes),
                        selected = config.reactivity == level,
                        onClick = { onSelectReactivity(level) }
                    )
                }
            }

            // 5. Performance Tier
            StudioSectionTitle(stringResource(Res.string.section_performance))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                PerformanceTier.entries.forEach { tier ->
                    StudioChip(
                        text = stringResource(tier.nameRes),
                        selected = config.performanceTier == tier,
                        onClick = { onSelectPerfTier(tier) }
                    )
                }
            }

            // 6. About
            StudioSectionTitle(stringResource(Res.string.section_about))
            val versionName = rememberAppVersionName()
            Text(
                text = stringResource(Res.string.about_version, versionName),
                color = Color.White.copy(alpha = 0.6f),
                fontSize = 15.sp
            )
            StudioChip(
                text = stringResource(Res.string.licenses_title),
                selected = false,
                onClick = onOpenLicenses
            )

            Spacer(Modifier.height(12.dp))
        }
    }
}

@Composable
private fun StudioSectionTitle(title: String) {
    Text(
        text = title,
        color = Color.White.copy(alpha = 0.72f),
        fontSize = 17.sp,
        fontWeight = FontWeight.SemiBold,
        style = MaterialTheme.typography.labelLarge
    )
}

@Composable
private fun StudioChip(
    text: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    Surface(
        color = if (selected) Color(0xFF0EA5E9).copy(alpha = 0.34f) else Color.White.copy(alpha = 0.08f),
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(
            width = 1.dp,
            color = if (selected) Color(0xFF38BDF8) else Color.White.copy(alpha = 0.14f)
        ),
        modifier = Modifier.focusRing(RoundedCornerShape(14.dp), inside = true).clickable(onClick = onClick)
    ) {
        Text(
            text = text,
            color = Color.White,
            fontSize = 17.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
        )
    }
}

/**
 * Circular border whose alpha follows the beat. [beatPulse] is read in the DRAW phase only, so a
 * 15Hz beat signal just redraws this ring instead of recomposing the whole playback HUD.
 */
private fun Modifier.beatPulseRing(beatPulse: () -> Float): Modifier = drawBehind {
    val strokePx = 2.dp.toPx()
    val alpha = (0.35f + beatPulse() * 0.45f).coerceIn(0.35f, 0.9f)
    drawCircle(
        color = Color.White.copy(alpha = alpha),
        radius = (size.minDimension - strokePx) / 2f,
        style = Stroke(width = strokePx)
    )
}

private fun formatTimeMs(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val min = totalSec / 60L
    val sec = totalSec % 60L
    return "$min:" + sec.toString().padStart(2, '0')
}

