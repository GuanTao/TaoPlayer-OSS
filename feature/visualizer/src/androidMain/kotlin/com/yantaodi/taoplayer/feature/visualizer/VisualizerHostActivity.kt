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

import android.app.SearchManager
import android.content.ComponentName
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.provider.Settings
import android.util.Log
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import com.yantaodi.taoplayer.core.playback.TaoMediaLibraryService
import com.yantaodi.taoplayer.feature.cartemplates.CarUxRestrictionsObserver
import com.yantaodi.taoplayer.feature.cartemplates.DrivingHandoff
import kotlinx.coroutines.launch

/**
 * The parked stage screen, shared by the full app and the open-source reference app. Each app
 * declares its own subclass in its manifest (the full app's class name is fixed: head units and
 * shortcuts address it) and supplies the view model factory, which decides the [StageExtension].
 *
 * Google Play for Cars compliance:
 * - Not `distractionOptimized`, so AAOS covers it when driving starts.
 * - Also watches [CarUxRestrictionsObserver]: rendering sleeps and the screen hands off to the
 *   distraction-optimized Car App page ([DrivingHandoff] brings it back once parked) while audio
 *   keeps playing in [TaoMediaLibraryService].
 */
abstract class VisualizerHostActivity : ComponentActivity() {

    /** The factory for [VisualizerViewModel]; one per process, so the stage keeps its state. */
    protected abstract fun visualizerViewModelFactory(): ViewModelProvider.Factory

    private var controllerFuture: ListenableFuture<MediaController>? = null
    private lateinit var viewModel: VisualizerViewModel
    private lateinit var carUxObserver: CarUxRestrictionsObserver

    // Permission asked by the request in flight, and whether the system would have explained it
    // before the request (see onAudioPermissionDenied)
    private var pendingAudioPermission: String? = null
    private var rationaleBeforeRequest = false

    private val requestAudioPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        viewModel.onAction(VisualizerAction.OnLocalPermissionResult(granted))
        val perm = pendingAudioPermission
        pendingAudioPermission = null
        if (!granted && perm != null) onAudioPermissionDenied(perm)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT)
        )
        super.onCreate(savedInstanceState)

        // AAOS Android 15+ irregular cutout compliance (never use SHORT_EDGES or DEFAULT)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            }
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        viewModel = ViewModelProvider(this, visualizerViewModelFactory())[VisualizerViewModel::class.java]

        carUxObserver = CarUxRestrictionsObserver(this)
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                carUxObserver.isDrivingRestricted.collect { restricted ->
                    viewModel.setDrivingRestricted(restricted)
                    // While moving this page shows only a static notice; the Car App playback
                    // page is distraction-optimized and has controls. It comes back here once
                    // parked (DrivingHandoff). Also covers starting the app while already moving.
                    if (restricted) handOffToCarPlayback()
                }
            }
        }

        // Only on a fresh launch: after process/activity recreation the same intent is redelivered
        // and would re-run the voice search, jumping away from whatever the user picked since.
        if (savedInstanceState == null) {
            handleVoiceSearchIntent(intent)
        }

        setContent {
            val uiState by viewModel.uiState.collectAsStateWithLifecycle()
            // Collected as a State but NOT read here: only the HUD leaves read it (derivedStateOf /
            // draw phase), so 15Hz metric updates never recompose this root.
            val hudMetricsState = viewModel.hudMetrics.collectAsStateWithLifecycle()
            val hudMetrics = remember(hudMetricsState) { { hudMetricsState.value } }

            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = androidx.compose.ui.graphics.Color(0xFF38BDF8),
                    secondary = androidx.compose.ui.graphics.Color(0xFFC084FC),
                    background = androidx.compose.ui.graphics.Color(0xFF04060D),
                    surface = androidx.compose.ui.graphics.Color(0xFF080D1B)
                )
            ) {
                VisualizerStageScreen(
                    uiState = uiState,
                    metrics = hudMetrics,
                    analysisEngine = viewModel.analysisEngine,
                    extension = viewModel.extension,
                    paletteSources = viewModel.paletteSources,
                    onAction = viewModel::onAction,
                    onRequestLocalAudioPermission = {
                        val perm = uiState.requiredAudioPermission
                        if (perm.isNotBlank()) {
                            pendingAudioPermission = perm
                            rationaleBeforeRequest = shouldShowRequestPermissionRationale(perm)
                            requestAudioPermissionLauncher.launch(perm)
                        }
                    }
                )
            }
        }
    }

    private fun handOffToCarPlayback() {
        runCatching { DrivingHandoff.handOff(this) }
            .onFailure { Log.w(TAG, "Car App playback handoff failed", it) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleVoiceSearchIntent(intent)
    }

    override fun onStart() {
        super.onStart()
        // Bind to TaoMediaLibraryService so Media3 manages foreground service & AAOS MediaSession lifecycle
        val sessionToken = SessionToken(this, ComponentName(this, TaoMediaLibraryService::class.java))
        controllerFuture = MediaController.Builder(this, sessionToken).buildAsync()
    }

    override fun onResume() {
        super.onResume()
        viewModel.refreshLocalPermissionState()
    }

    override fun onStop() {
        controllerFuture?.let { MediaController.releaseFuture(it) }
        controllerFuture = null
        super.onStop()
    }

    override fun onDestroy() {
        carUxObserver.close()
        super.onDestroy()
    }

    /**
     * A denial used to be silent: the button did nothing and, after "don't ask again", the system
     * stopped showing the dialog at all, so the user had no way back. Once the dialog can no longer
     * appear (asked before, and no rationale either side of the request), send the user to the app's
     * settings page instead; otherwise just say that the built-in tracks keep playing.
     */
    private fun onAudioPermissionDenied(perm: String) {
        val prefs = getSharedPreferences(PERMISSION_PREFS, MODE_PRIVATE)
        val askedBefore = prefs.getBoolean(KEY_AUDIO_ASKED, false)
        prefs.edit().putBoolean(KEY_AUDIO_ASKED, true).apply()
        val blocked = askedBefore && !rationaleBeforeRequest && !shouldShowRequestPermissionRationale(perm)
        if (blocked) {
            val appName = applicationInfo.loadLabel(packageManager)
            Toast.makeText(this, getString(R.string.audio_permission_blocked, appName), Toast.LENGTH_LONG).show()
            runCatching {
                startActivity(
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null))
                )
            }
        } else {
            Toast.makeText(this, R.string.audio_permission_denied, Toast.LENGTH_SHORT).show()
        }
    }

    private fun handleVoiceSearchIntent(incoming: Intent?) {
        if (incoming?.action == MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH) {
            val query = incoming.getStringExtra(SearchManager.QUERY)
            viewModel.handleVoiceSearch(query)
        }
    }

    private companion object {
        const val TAG = "VisualizerActivity"
        const val PERMISSION_PREFS = "tao_permission_prompts"
        const val KEY_AUDIO_ASKED = "audio_permission_asked"
    }
}
