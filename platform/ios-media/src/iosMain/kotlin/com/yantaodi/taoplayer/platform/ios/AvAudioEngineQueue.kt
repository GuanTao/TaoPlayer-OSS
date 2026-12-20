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

package com.yantaodi.taoplayer.platform.ios

import com.yantaodi.taoplayer.core.audioanalysis.AudioAnalysisEngine
import com.yantaodi.taoplayer.core.audioanalysis.offerPcmFloat
import com.yantaodi.taoplayer.core.model.AudioTrack
import com.yantaodi.taoplayer.core.model.PlaybackRepeatMode
import com.yantaodi.taoplayer.shared.foundation.TaoLog
import com.yantaodi.taoplayer.shared.playback.PlayOrder
import com.yantaodi.taoplayer.shared.playback.PlaybackEngine
import com.yantaodi.taoplayer.shared.playback.QueueEngine
import kotlinx.cinterop.ObjCObjectVar
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.value
import platform.AVFAudio.AVAudioEngine
import platform.AVFAudio.AVAudioEngineConfigurationChangeNotification
import platform.AVFAudio.AVAudioFile
import platform.AVFAudio.AVAudioFormat
import platform.AVFAudio.AVAudioPlayerNode
import platform.AVFAudio.AVAudioPlayerNodeCompletionDataPlayedBack
import platform.Foundation.NSError
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSOperationQueue
import platform.Foundation.NSURL
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue

/** One playlist entry: the track id (media id) and its URI, resolved to a file when it plays. */
class IosQueueItem(val mediaId: String, val uri: String)

/**
 * [PlaybackEngine] on `AVAudioEngine` (docs/IOS.md, section 4.1): one `AVAudioPlayerNode` into the
 * main mixer, one `AVAudioFile` per item, the queue order from the shared [PlayOrder]. A tap on the
 * mixer feeds [analysis]. Main thread only, like the controller; render-thread callbacks are moved
 * to the main queue first.
 *
 * States follow Media3: IDLE until [prepare] (and again after an error), READY with an item open,
 * ENDED after the last item with repeat off. [playWhenReady] is the user's intent, [isPlaying]
 * whether audio is rendering.
 */
class AvAudioEngineQueue(
    private val analysis: AudioAnalysisEngine,
    private val resolveUrl: (String) -> NSURL? = IosPaths::resolve
) : QueueEngine<IosQueueItem> {

    private val audioEngine = AVAudioEngine()
    private val node = AVAudioPlayerNode()
    private val playOrder = PlayOrder()
    private val listeners = mutableListOf<PlaybackEngine.Listener>()

    private var items: List<IosQueueItem> = emptyList()
    private var index = 0
    private var file: AVAudioFile? = null
    private var connectedFormat: AVAudioFormat? = null

    // First frame of the scheduled segment: the node's sample time counts from there
    private var segmentStartFrame = 0L
    // Position while nothing renders (paused, idle, ended), and where the next open starts
    private var heldPositionMs = 0L
    // Bumped whenever scheduled segments are dropped (stop, seek, new item), so their completion
    // callbacks (AVAudioPlayerNode calls them on stop too) are ignored
    private var generation = 0

    private var currentState = PlaybackEngine.State.IDLE
    private var intentToPlay = false
    private var rendering = false
    private var currentRepeat = PlaybackRepeatMode.ALL
    private var currentError: PlaybackEngine.Error? = null

    init {
        audioEngine.attachNode(node)
        audioEngine.connect(node, audioEngine.mainMixerNode, null)
        installAnalysisTap()
        // Route or sample-rate changes (CarPlay, AirPlay, headphones) stop the engine: reopen the
        // item where it was and carry on
        NSNotificationCenter.defaultCenter.addObserverForName(
            name = AVAudioEngineConfigurationChangeNotification,
            `object` = audioEngine,
            queue = NSOperationQueue.mainQueue,
            usingBlock = { _ -> onEngineConfigurationChange() }
        )
    }

    // ---- QueueEngine / PlaybackEngine ----

    override val isPlaying: Boolean get() = rendering
    override val playWhenReady: Boolean get() = intentToPlay
    override val state: PlaybackEngine.State get() = currentState
    override val positionMs: Long get() = currentPositionMs()
    override val durationMs: Long?
        get() = file?.let { framesToMs(it.length, it.processingFormat.sampleRate) }
    override val bufferedPositionMs: Long get() = durationMs ?: 0L
    override val currentMediaId: String? get() = items.getOrNull(index)?.mediaId
    override val currentIndex: Int get() = index
    override val itemCount: Int get() = items.size
    override fun mediaIdAt(index: Int): String = items[index].mediaId
    override val hasNext: Boolean get() = playOrder.next(index, currentRepeat) != null
    override val hasPrevious: Boolean get() = playOrder.previous(index, currentRepeat) != null
    override val hasError: Boolean get() = currentError != null

    override var shuffleEnabled: Boolean
        get() = playOrder.shuffleEnabled
        set(value) {
            if (value == playOrder.shuffleEnabled) return
            playOrder.setShuffle(value, index)
            notify { it.onShuffleChanged(value) }
        }

    override var repeatMode: PlaybackRepeatMode
        get() = currentRepeat
        set(value) {
            if (value == currentRepeat) return
            currentRepeat = value
            notify { it.onRepeatModeChanged(value) }
        }

    override fun play() {
        setIntentToPlay(true)
        // A listener may have paused again (the controller's startup hold)
        if (intentToPlay && currentState == PlaybackEngine.State.READY) startRendering()
    }

    override fun pause() {
        setIntentToPlay(false)
        stopRendering()
    }

    override fun prepare() {
        currentError = null
        if (items.isEmpty()) {
            setState(PlaybackEngine.State.ENDED)
            return
        }
        if (!openCurrent(heldPositionMs)) return
        setState(PlaybackEngine.State.READY)
        if (intentToPlay) startRendering()
    }

    override fun seekTo(positionMs: Long) {
        if (items.isEmpty()) return
        heldPositionMs = positionMs.coerceAtLeast(0L)
        if (file == null || currentError != null) return
        val wasRendering = rendering
        rendering = false
        scheduleFrom(heldPositionMs)
        if (currentState == PlaybackEngine.State.ENDED) setState(PlaybackEngine.State.READY)
        if (intentToPlay && currentState == PlaybackEngine.State.READY) startRendering(quiet = true)
        reconcileRendering(wasRendering)
    }

    override fun seekTo(index: Int, positionMs: Long) {
        if (index !in items.indices) return
        moveTo(index, positionMs.coerceAtLeast(0L), PlaybackEngine.Transition.SEEK)
    }

    override fun seekToNext() {
        playOrder.next(index, currentRepeat)?.let { seekTo(it, 0L) }
    }

    override fun seekToPrevious() {
        playOrder.previous(index, currentRepeat)?.let { seekTo(it, 0L) }
    }

    override fun playOrderEdgeIndex(first: Boolean): Int? = if (first) playOrder.first() else playOrder.last()

    override fun addListener(listener: PlaybackEngine.Listener) {
        listeners += listener
    }

    override fun itemFor(track: AudioTrack): IosQueueItem = IosQueueItem(track.id, track.uri)

    override fun setItems(items: List<IosQueueItem>, startIndex: Int, startPositionMs: Long) {
        dropScheduled()
        this.items = items
        index = if (items.isEmpty()) 0 else startIndex.coerceIn(0, items.size - 1)
        playOrder.reset(items.size, index, playOrder.shuffleEnabled)
        heldPositionMs = startPositionMs.coerceAtLeast(0L)
        currentError = null
        file = null
        val wasPrepared = currentState != PlaybackEngine.State.IDLE
        val wasRendering = rendering
        rendering = false
        notify { it.onPlaylistChanged() }
        if (wasPrepared) {
            if (items.isEmpty()) {
                setState(PlaybackEngine.State.ENDED)
            } else if (openCurrent(heldPositionMs)) {
                setState(PlaybackEngine.State.READY)
            }
        }
        notify { it.onItemTransition(currentMediaId, PlaybackEngine.Transition.PLAYLIST_CHANGED) }
        if (intentToPlay && currentState == PlaybackEngine.State.READY) startRendering(quiet = true)
        reconcileRendering(wasRendering)
    }

    // ---- Items and segments ----

    /** Makes [newIndex] current at [startMs]; opens it when prepared and keeps playing if it was. */
    private fun moveTo(newIndex: Int, startMs: Long, transition: PlaybackEngine.Transition) {
        dropScheduled()
        index = newIndex
        heldPositionMs = startMs
        file = null
        // Moving on while playing keeps isPlaying true, like Media3: no false / true flicker
        val wasRendering = rendering
        rendering = false
        // After an error the engine waits for prepare(), like Media3
        val opened = currentError == null && currentState != PlaybackEngine.State.IDLE && openCurrent(startMs)
        if (opened) setState(PlaybackEngine.State.READY)
        notify { it.onItemTransition(currentMediaId, transition) }
        if (opened && intentToPlay && currentState == PlaybackEngine.State.READY) startRendering(quiet = true)
        reconcileRendering(wasRendering)
    }

    /** Opens the current item and schedules it from [startMs]. False (and an error) when it cannot be opened. */
    private fun openCurrent(startMs: Long): Boolean {
        dropScheduled()
        file = null
        val item = items.getOrNull(index) ?: return false
        val url = resolveUrl(item.uri)
        if (url == null) {
            fail(PlaybackEngine.Error(ERROR_UNSUPPORTED_URI, "Unsupported location"))
            return false
        }
        val opened = openFile(url) ?: return false
        file = opened
        connectFormat(opened.processingFormat)
        scheduleFrom(startMs)
        return true
    }

    private fun openFile(url: NSURL): AVAudioFile? = memScoped {
        val error = alloc<ObjCObjectVar<NSError?>>()
        val opened = try {
            AVAudioFile(forReading = url, error = error.ptr)
        } catch (t: Throwable) {
            null
        }
        val nsError = error.value
        if (opened == null || nsError != null) {
            fail(
                PlaybackEngine.Error(
                    code = nsError?.code?.toInt() ?: ERROR_OPEN_FAILED,
                    codeName = nsError?.let { "${it.domain} ${it.code}" } ?: "Cannot open file"
                )
            )
            null
        } else {
            opened
        }
    }

    /** Connects the node in the file's format (mono / stereo, its sample rate) when it changed. */
    private fun connectFormat(format: AVAudioFormat) {
        val current = connectedFormat
        if (current != null && current.sampleRate == format.sampleRate && current.channelCount == format.channelCount) {
            return
        }
        audioEngine.disconnectNodeOutput(node)
        audioEngine.connect(node, audioEngine.mainMixerNode, format)
        connectedFormat = format
    }

    /** Schedules the open file from [startMs] to its end. The node is stopped; [startRendering] plays it. */
    private fun scheduleFrom(startMs: Long) {
        val f = file ?: return
        dropScheduled()
        val rate = f.processingFormat.sampleRate
        val total = f.length
        val start = msToFrames(startMs, rate).coerceIn(0L, (total - 1).coerceAtLeast(0L))
        segmentStartFrame = start
        heldPositionMs = framesToMs(start, rate)
        val frames = (total - start).coerceAtLeast(0L)
        val scheduledGeneration = generation
        node.scheduleSegment(
            f,
            startingFrame = start,
            frameCount = frames.toUInt(),
            atTime = null,
            completionCallbackType = AVAudioPlayerNodeCompletionDataPlayedBack,
            completionHandler = { _ ->
                dispatch_async(dispatch_get_main_queue()) { onSegmentPlayedBack(scheduledGeneration) }
            }
        )
        analysis.onAudioStreamFlushed()
    }

    /** Stops the node and invalidates the completion callbacks of everything scheduled so far. */
    private fun dropScheduled() {
        generation++
        node.stop()
    }

    private fun onSegmentPlayedBack(scheduledGeneration: Int) {
        if (scheduledGeneration != generation) return
        when (val next = playOrder.afterEnd(index, currentRepeat)) {
            is PlayOrder.AfterEnd.Repeat -> moveTo(next.index, 0L, PlaybackEngine.Transition.REPEAT)
            is PlayOrder.AfterEnd.Next -> moveTo(next.index, 0L, PlaybackEngine.Transition.AUTO)
            PlayOrder.AfterEnd.Ended -> {
                heldPositionMs = durationMs ?: heldPositionMs
                setRendering(false)
                setState(PlaybackEngine.State.ENDED)
            }
        }
    }

    // ---- Rendering ----

    /** Plays the scheduled segment. [quiet]: the caller reports the change ([reconcileRendering]). */
    private fun startRendering(quiet: Boolean = false) {
        if (rendering || file == null) return
        if (!audioEngine.running && !startEngine()) return
        node.play()
        if (quiet) rendering = true else setRendering(true)
    }

    /** Reports isPlaying once after a change that set [rendering] quietly. */
    private fun reconcileRendering(wasRendering: Boolean) {
        if (rendering != wasRendering) notify { it.onIsPlayingChanged(rendering) }
    }

    private fun stopRendering() {
        if (!rendering) return
        heldPositionMs = currentPositionMs()
        node.pause()
        audioEngine.pause()
        setRendering(false)
    }

    private fun startEngine(): Boolean = memScoped {
        val error = alloc<ObjCObjectVar<NSError?>>()
        val started = audioEngine.startAndReturnError(error.ptr)
        if (!started) {
            val nsError = error.value
            TaoLog.e(TAG, "AVAudioEngine did not start: ${nsError?.localizedDescription}")
            fail(PlaybackEngine.Error(nsError?.code?.toInt() ?: ERROR_ENGINE_START, "Audio output unavailable"))
        } else {
            analysis.configureAudioFormat(audioEngine.mainMixerNode.outputFormatForBus(0u).sampleRate.toInt())
        }
        started
    }

    private fun onEngineConfigurationChange() {
        if (file == null || currentError != null) return
        val resumeAt = currentPositionMs()
        val wasRendering = rendering
        rendering = false
        connectedFormat = null
        if (openCurrent(resumeAt) && wasRendering) startRendering(quiet = true)
        reconcileRendering(wasRendering)
    }

    private fun installAnalysisTap() {
        val analysis = analysis
        audioEngine.mainMixerNode.installTapOnBus(0u, TAP_BUFFER_FRAMES, null) { buffer, _ ->
            val pcm = buffer ?: return@installTapOnBus
            val channels = pcm.floatChannelData ?: return@installTapOnBus
            analysis.offerPcmFloat(channels, pcm.frameLength.toInt(), pcm.format.channelCount.toInt())
        }
    }

    private fun currentPositionMs(): Long {
        if (!rendering) return heldPositionMs
        val f = file ?: return heldPositionMs
        val nodeTime = node.lastRenderTime ?: return heldPositionMs
        val playerTime = node.playerTimeForNodeTime(nodeTime) ?: return heldPositionMs
        val frames = segmentStartFrame + playerTime.sampleTime.coerceAtLeast(0L)
        val rate = f.processingFormat.sampleRate
        return framesToMs(frames.coerceAtMost(f.length), rate)
    }

    private fun fail(error: PlaybackEngine.Error) {
        dropScheduled()
        file = null
        currentError = error
        setRendering(false)
        setState(PlaybackEngine.State.IDLE)
        notify { it.onError(error) }
    }

    // ---- State and listeners ----

    private fun setState(state: PlaybackEngine.State) {
        if (state == currentState) return
        currentState = state
        notify { it.onStateChanged(state) }
    }

    private fun setRendering(value: Boolean) {
        if (value == rendering) return
        rendering = value
        notify { it.onIsPlayingChanged(value) }
    }

    private fun setIntentToPlay(value: Boolean) {
        if (value == intentToPlay) return
        intentToPlay = value
        notify { it.onPlayWhenReadyChanged(value) }
    }

    private inline fun notify(event: (PlaybackEngine.Listener) -> Unit) {
        listeners.toList().forEach(event)
    }

    private companion object {
        const val TAG = "TaoAvEngine"
        const val TAP_BUFFER_FRAMES = 1024u
        const val ERROR_OPEN_FAILED = -1
        const val ERROR_UNSUPPORTED_URI = -2
        const val ERROR_ENGINE_START = -3

        fun framesToMs(frames: Long, sampleRate: Double): Long =
            if (sampleRate <= 0.0) 0L else (frames * 1000.0 / sampleRate).toLong()

        fun msToFrames(ms: Long, sampleRate: Double): Long = (ms * sampleRate / 1000.0).toLong()
    }
}
