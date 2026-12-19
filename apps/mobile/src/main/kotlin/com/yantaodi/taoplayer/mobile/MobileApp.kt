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

package com.yantaodi.taoplayer.mobile

import android.graphics.BitmapFactory
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.yantaodi.taoplayer.core.model.AudioTrack
import com.yantaodi.taoplayer.core.model.StorageSourceType
import com.yantaodi.taoplayer.core.playback.CoverArtProvider
import com.yantaodi.taoplayer.core.playback.TaoPlaybackRuntime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private val Accent = Color(0xFF00D2FF)

private val MobileColors = darkColorScheme(
    primary = Accent,
    secondary = Color(0xFF7B2CBF),
    background = Color(0xFF04060D),
    surface = Color(0xFF04060D),
    surfaceContainer = Color(0xFF10131C),
)

@Composable
fun MobileApp(runtime: TaoPlaybackRuntime, onUsePhoneMusic: () -> Unit) {
    MaterialTheme(colorScheme = MobileColors) {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            val library by runtime.libraryFlow.collectAsStateWithLifecycle()
            val snapshot by runtime.playbackSnapshot.collectAsStateWithLifecycle()
            val storage by runtime.storageStatus.collectAsStateWithLifecycle()
            var tab by rememberSaveable { mutableIntStateOf(0) }
            var nowPlayingOpen by rememberSaveable { mutableStateOf(false) }

            if (nowPlayingOpen) {
                BackHandler { nowPlayingOpen = false }
                NowPlayingScreen(
                    runtime = runtime,
                    track = snapshot.currentTrack,
                    isPlaying = snapshot.isPlaying,
                    positionMs = snapshot.positionMs,
                    durationMs = snapshot.durationMs,
                    onClose = { nowPlayingOpen = false },
                )
                return@Surface
            }

            Column(modifier = Modifier.fillMaxSize()) {
                Box(modifier = Modifier.fillMaxWidth()) {
                    // The aurora behind the header, fading into the page
                    AuroraStage(runtime, snapshot.currentTrack, Modifier.matchParentSize())
                    Box(
                        Modifier.matchParentSize().background(
                            // Dimmed so the header text stays readable over bright waves
                            Brush.verticalGradient(
                                0f to Color.Black.copy(alpha = 0.45f),
                                0.6f to Color.Black.copy(alpha = 0.55f),
                                1f to MaterialTheme.colorScheme.background,
                            )
                        )
                    )
                    Header(
                    sourceLabel = storage.volumeLabel,
                    statusMessage = storage.statusMessage,
                    onPhoneStorage = storage.activeSource == StorageSourceType.LOCAL_MEDIA_STORE,
                    onUsePhoneMusic = onUsePhoneMusic,
                    onRescan = runtime::rescanActiveSource,
                    onUseDemo = runtime::switchToDemoTracks,
                    modifier = Modifier.statusBarsPadding().padding(bottom = 24.dp),
                )
                }
                PrimaryTabRow(selectedTabIndex = tab, containerColor = MaterialTheme.colorScheme.background) {
                    Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text(stringResource(R.string.tab_tracks)) })
                    Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text(stringResource(R.string.tab_folders)) })
                }
                Box(modifier = Modifier.weight(1f)) {
                    val currentId = snapshot.currentTrack?.id
                    when (tab) {
                        0 -> TrackList(library, currentId) { runtime.playTrackById(it.id) }
                        else -> FolderList(library) { runtime.playFolder(it) }
                    }
                }
                NowPlayingBar(
                    track = snapshot.currentTrack,
                    isPlaying = snapshot.isPlaying,
                    positionMs = snapshot.positionMs,
                    durationMs = snapshot.durationMs,
                    runtime = runtime,
                    onOpen = { nowPlayingOpen = true },
                )
            }
        }
    }
}

@Composable
private fun Header(
    sourceLabel: String,
    statusMessage: String?,
    onPhoneStorage: Boolean,
    onUsePhoneMusic: () -> Unit,
    onRescan: () -> Unit,
    onUseDemo: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
        Text(stringResource(R.string.app_name), fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
        Text(sourceLabel, color = Accent, fontSize = 14.sp)
        if (!statusMessage.isNullOrBlank()) {
            Text(statusMessage, fontSize = 13.sp, color = Color.White.copy(alpha = 0.7f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            if (onPhoneStorage) {
                TextButton(onClick = onRescan) { Text(stringResource(R.string.action_rescan)) }
                TextButton(onClick = onUseDemo) { Text(stringResource(R.string.action_use_demo)) }
            } else {
                TextButton(onClick = onUsePhoneMusic) { Text(stringResource(R.string.action_use_phone_music)) }
            }
        }
        Text(stringResource(R.string.android_auto_hint), fontSize = 12.sp, color = Color.White.copy(alpha = 0.5f))
    }
}

@Composable
private fun TrackList(tracks: List<AudioTrack>, currentId: String?, onPlay: (AudioTrack) -> Unit) {
    LazyColumn(modifier = Modifier.fillMaxSize()) {
        items(tracks, key = { it.id }) { track ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onPlay(track) }
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Cover(track, size = 44)
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        track.displayTitle,
                        color = if (track.id == currentId) Accent else Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        "${track.displayArtist} · ${track.formatBadge}",
                        fontSize = 13.sp,
                        color = Color.White.copy(alpha = 0.6f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            HorizontalDivider(color = Color.White.copy(alpha = 0.06f))
        }
    }
}

@Composable
private fun FolderList(tracks: List<AudioTrack>, onPlay: (String) -> Unit) {
    val folders = remember(tracks) { tracks.groupBy { it.folderPath }.toSortedMap() }
    LazyColumn(modifier = Modifier.fillMaxSize()) {
        items(folders.entries.toList(), key = { it.key }) { (path, folderTracks) ->
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onPlay(path) }
                    .padding(horizontal = 16.dp, vertical = 12.dp),
            ) {
                Text(path.substringAfterLast('/').ifEmpty { "/" }, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    pluralStringResource(R.plurals.folder_track_count, folderTracks.size, folderTracks.size),
                    fontSize = 13.sp,
                    color = Color.White.copy(alpha = 0.6f),
                )
            }
            HorizontalDivider(color = Color.White.copy(alpha = 0.06f))
        }
    }
}

@Composable
private fun NowPlayingBar(
    track: AudioTrack?,
    isPlaying: Boolean,
    positionMs: Long,
    durationMs: Long,
    runtime: TaoPlaybackRuntime,
    onOpen: () -> Unit,
) {
    val shownPosition = rememberShownPosition(positionMs, isPlaying)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .navigationBarsPadding(),
    ) {
        if (durationMs > 0) {
            LinearProgressIndicator(
                progress = { (shownPosition.toFloat() / durationMs).coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth(),
                color = Accent,
                trackColor = Color.White.copy(alpha = 0.1f),
                drawStopIndicator = {},
            )
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(enabled = track != null, onClick = onOpen)
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (track != null) Cover(track, size = 52)
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    track?.displayTitle ?: stringResource(R.string.nothing_playing),
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (track != null) {
                    Text(
                        track.displayArtist,
                        fontSize = 13.sp,
                        color = Color.White.copy(alpha = 0.6f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            ControlButton(ControlIcon.PREVIOUS, stringResource(R.string.action_previous), runtime::skipPrevious)
            ControlButton(
                if (isPlaying) ControlIcon.PAUSE else ControlIcon.PLAY,
                stringResource(if (isPlaying) R.string.action_pause else R.string.action_play),
                runtime::togglePlayPause,
            )
            ControlButton(ControlIcon.NEXT, stringResource(R.string.action_next), runtime::skipNext)
        }
    }
}

/** The snapshot's position only moves on events; tick it while playing. */
@Composable
private fun rememberShownPosition(positionMs: Long, isPlaying: Boolean): Long {
    var shown by remember { mutableLongStateOf(positionMs) }
    LaunchedEffect(positionMs, isPlaying) {
        shown = positionMs
        val start = System.nanoTime()
        while (isPlaying) {
            delay(500)
            shown = positionMs + (System.nanoTime() - start) / 1_000_000
        }
    }
    return shown
}

/** Full screen: the aurora, with the cover, the title and the controls over it. */
@Composable
private fun NowPlayingScreen(
    runtime: TaoPlaybackRuntime,
    track: AudioTrack?,
    isPlaying: Boolean,
    positionMs: Long,
    durationMs: Long,
    onClose: () -> Unit,
) {
    val shownPosition = rememberShownPosition(positionMs, isPlaying)
    Box(modifier = Modifier.fillMaxSize()) {
        AuroraStage(runtime, track, Modifier.fillMaxSize())
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(
                    0.5f to Color.Transparent,
                    1f to Color.Black.copy(alpha = 0.75f),
                )
            )
        )
        Column(
            modifier = Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding(),
        ) {
            TextButton(onClick = onClose, modifier = Modifier.padding(8.dp)) {
                Text(stringResource(R.string.action_library))
            }
            Spacer(Modifier.weight(1f))
            Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 16.dp)) {
                if (track != null) Cover(track, size = 96)
                Spacer(Modifier.height(16.dp))
                Text(
                    track?.displayTitle ?: stringResource(R.string.nothing_playing),
                    fontSize = 24.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (track != null) {
                    Text(track.displayArtist, fontSize = 16.sp, color = Color.White.copy(alpha = 0.75f), maxLines = 1)
                }
                Spacer(Modifier.height(16.dp))
                if (durationMs > 0) {
                    LinearProgressIndicator(
                        progress = { (shownPosition.toFloat() / durationMs).coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth(),
                        color = Accent,
                        trackColor = Color.White.copy(alpha = 0.2f),
                        drawStopIndicator = {},
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                ) {
                    ControlButton(ControlIcon.PREVIOUS, stringResource(R.string.action_previous), runtime::skipPrevious)
                    ControlButton(
                        if (isPlaying) ControlIcon.PAUSE else ControlIcon.PLAY,
                        stringResource(if (isPlaying) R.string.action_pause else R.string.action_play),
                        runtime::togglePlayPause,
                    )
                    ControlButton(ControlIcon.NEXT, stringResource(R.string.action_next), runtime::skipNext)
                }
            }
        }
    }
}

private enum class ControlIcon { PREVIOUS, PLAY, PAUSE, NEXT }

@Composable
private fun ControlButton(icon: ControlIcon, label: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(48.dp)
            .clip(RoundedCornerShape(24.dp))
            .clickable(onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.size(22.dp)) { drawControlIcon(icon) }
    }
}

/** Plain shapes: text glyphs such as U+23F8 turn into colour emoji on some phones. */
private fun DrawScope.drawControlIcon(icon: ControlIcon) {
    val w = size.width
    val h = size.height
    val bar = w * 0.14f
    fun triangle(left: Float, right: Float, pointRight: Boolean) {
        val path = Path().apply {
            if (pointRight) {
                moveTo(left, 0f); lineTo(right, h / 2); lineTo(left, h)
            } else {
                moveTo(right, 0f); lineTo(left, h / 2); lineTo(right, h)
            }
            close()
        }
        drawPath(path, Color.White)
    }
    when (icon) {
        ControlIcon.PLAY -> triangle(w * 0.15f, w * 0.95f, pointRight = true)
        ControlIcon.PAUSE -> {
            drawRect(Color.White, topLeft = Offset(w * 0.18f, 0f), size = Size(w * 0.22f, h))
            drawRect(Color.White, topLeft = Offset(w * 0.60f, 0f), size = Size(w * 0.22f, h))
        }
        ControlIcon.PREVIOUS -> {
            drawRect(Color.White, topLeft = Offset(w * 0.08f, 0f), size = Size(bar, h))
            triangle(w * 0.22f, w * 0.92f, pointRight = false)
        }
        ControlIcon.NEXT -> {
            triangle(w * 0.08f, w * 0.78f, pointRight = true)
            drawRect(Color.White, topLeft = Offset(w * 0.92f - bar, 0f), size = Size(bar, h))
        }
    }
}

/** Cover from CoverArtProvider (the same art Android Auto shows), or a plain tile while it loads. */
@Composable
private fun Cover(track: AudioTrack, size: Int) {
    val context = LocalContext.current
    val image by produceState<ImageBitmap?>(initialValue = null, track.id) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val uri = CoverArtProvider.coverUri(track) ?: return@runCatching null
                context.contentResolver.openInputStream(uri)?.use { stream ->
                    val options = BitmapFactory.Options().apply { inSampleSize = 2 }
                    BitmapFactory.decodeStream(stream, null, options)?.asImageBitmap()
                }
            }.getOrNull()
        }
    }
    val shape = RoundedCornerShape(6.dp)
    val bitmap = image
    if (bitmap != null) {
        Image(
            bitmap = bitmap,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.size(size.dp).clip(shape),
        )
    } else {
        Box(modifier = Modifier.size(size.dp).clip(shape).background(Color.White.copy(alpha = 0.08f)))
    }
}
