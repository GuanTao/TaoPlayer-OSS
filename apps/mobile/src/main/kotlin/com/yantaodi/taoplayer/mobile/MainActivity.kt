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

import android.app.SearchManager
import android.content.ComponentName
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.provider.MediaStore
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import com.yantaodi.taoplayer.core.playback.TaoMediaLibraryService
import com.yantaodi.taoplayer.core.playback.TaoPlaybackRuntime

/**
 * The phone screen: the library of the active source and a small player. In the car, Android Auto
 * shows the Car App (TaoCarAppService) instead; both drive the same [TaoPlaybackRuntime].
 */
class MainActivity : ComponentActivity() {

    private val runtime by lazy { TaoPlaybackRuntime.getInstance(application) }
    private var controllerFuture: ListenableFuture<MediaController>? = null

    private val audioPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            runtime.switchToLocalStorage()
        } else {
            Toast.makeText(this, R.string.audio_permission_denied, Toast.LENGTH_SHORT).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // Always dark, so light bar icons
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        setContent {
            MobileApp(runtime = runtime, onUsePhoneMusic = ::usePhoneMusic)
        }
        if (savedInstanceState == null) handleVoiceSearch(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleVoiceSearch(intent)
    }

    override fun onStart() {
        super.onStart()
        // Bound while visible, so Media3 runs the session and its foreground service
        val token = SessionToken(this, ComponentName(this, TaoMediaLibraryService::class.java))
        controllerFuture = MediaController.Builder(this, token).buildAsync()
    }

    override fun onStop() {
        controllerFuture?.let { MediaController.releaseFuture(it) }
        controllerFuture = null
        super.onStop()
    }

    private fun usePhoneMusic() {
        val scanner = runtime.storageCoordinator.localScanner
        if (scanner.hasPermission()) {
            runtime.switchToLocalStorage()
        } else {
            audioPermission.launch(scanner.requiredAudioPermission())
        }
    }

    private fun handleVoiceSearch(incoming: Intent?) {
        if (incoming?.action == MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH) {
            runtime.playFromSearch(incoming.getStringExtra(SearchManager.QUERY))
        }
    }
}
