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

package com.yantaodi.taoplayer.feature.cartemplates

import android.annotation.SuppressLint
import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.pm.ResolveInfo
import android.content.pm.ServiceInfo
import android.provider.MediaStore
import androidx.car.app.HandshakeInfo
import androidx.car.app.SessionInfo
import androidx.car.app.media.model.MediaPlaybackTemplate
import androidx.car.app.model.ListTemplate
import androidx.car.app.model.PaneTemplate
import androidx.car.app.model.TabTemplate
import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.model.CarIcon
import androidx.car.app.model.ItemList
import androidx.car.app.model.Row
import androidx.car.app.model.Tab
import kotlinx.coroutines.flow.MutableStateFlow
import com.yantaodi.taoplayer.shared.library.BrowseSectionProvider
import androidx.car.app.testing.ScreenController
import androidx.car.app.testing.SessionController
import androidx.car.app.testing.TestCarContext
import androidx.car.app.testing.TestScreenManager
import androidx.lifecycle.Lifecycle
import androidx.media3.session.MediaLibraryService
import androidx.test.core.app.ApplicationProvider
import com.yantaodi.taoplayer.core.playback.TaoMediaLibraryService
import com.yantaodi.taoplayer.core.playback.TaoPlaybackRuntime
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Official Android for Cars App Library testing harness (`androidx.car.app.testing`) tests for
 * [TaoCarAppService], [TaoCarSession], [DrivingBrowseScreen], [DrivingPlaybackScreen], and
 * [DrivingHandoff].
 */
@SuppressLint("RestrictedApi")
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TaoCarAppTemplatesTest {

    private lateinit var app: Application
    private lateinit var testCarContext: TestCarContext
    private lateinit var runtime: TaoPlaybackRuntime

    @Before
    fun setUp() {
        CarMediaTokenState.reset()
        app = ApplicationProvider.getApplicationContext()
        val pm = shadowOf(app.packageManager)
        val serviceComponent = ComponentName(app, TaoMediaLibraryService::class.java)
        pm.addOrUpdateService(
            ServiceInfo().apply {
                packageName = serviceComponent.packageName
                name = serviceComponent.className
                exported = true
            }
        )
        pm.addIntentFilterForService(
            serviceComponent,
            IntentFilter(MediaLibraryService.SERVICE_INTERFACE)
        )
        testCarContext = TestCarContext.createCarContext(app)
        runtime = TaoPlaybackRuntime.getInstance(app)
    }

    @After
    fun tearDown() {
        CarMediaTokenState.reset()
    }

    private fun TestCarContext.setHostApiLevel(level: Int) {
        updateHandshakeInfo(HandshakeInfo(DrivingHandoff.TEMPLATES_HOST_PACKAGE, level))
    }

    @Test
    fun drivingPlaybackScreen_usesMediaPlaybackTemplate_whenApi8FeatureAndTokenReady() {
        testCarContext.setHostApiLevel(8)
        shadowOf(app.packageManager).setSystemFeature(FEATURE_TEMPLATES_HOST_MEDIA, true)
        CarMediaTokenState.markRegistered()

        val screen = DrivingPlaybackScreen(testCarContext, runtime)
        val controller = ScreenController(screen)
        controller.moveToState(Lifecycle.State.RESUMED)

        val template = screen.onGetTemplate()
        assertTrue(
            "Expected frame-1 MediaPlaybackTemplate when host supports media templates and token is registered, got ${template::class.java.simpleName}",
            template is MediaPlaybackTemplate
        )
        controller.moveToState(Lifecycle.State.DESTROYED)
    }

    @Test
    fun drivingPlaybackScreen_fallsBackToPaneTemplate_whenFeatureMissingOnApi8Host() {
        // Simulates Honda IVI (Android 13): CAL API 8 negotiated, but no templates_host.media feature
        testCarContext.setHostApiLevel(8)
        shadowOf(app.packageManager).setSystemFeature(FEATURE_TEMPLATES_HOST_MEDIA, false)
        CarMediaTokenState.markRegistered()

        val screen = DrivingPlaybackScreen(testCarContext, runtime)
        val controller = ScreenController(screen)
        controller.moveToState(Lifecycle.State.RESUMED)

        val template = screen.onGetTemplate()
        assertTrue(
            "Expected PaneTemplate fallback when templates_host.media feature is absent, got ${template::class.java.simpleName}",
            template is PaneTemplate
        )
        controller.moveToState(Lifecycle.State.DESTROYED)
    }

    @Test
    fun drivingPlaybackScreen_fallsBackToPaneTemplate_whenTokenNotRegisteredYet() {
        testCarContext.setHostApiLevel(8)
        shadowOf(app.packageManager).setSystemFeature(FEATURE_TEMPLATES_HOST_MEDIA, true)
        CarMediaTokenState.reset()

        val screen = DrivingPlaybackScreen(testCarContext, runtime)
        val controller = ScreenController(screen)
        controller.moveToState(Lifecycle.State.RESUMED)

        val template = screen.onGetTemplate()
        assertTrue(
            "Expected PaneTemplate fallback before token registration completes",
            template is PaneTemplate
        )
        controller.moveToState(Lifecycle.State.DESTROYED)
    }

    @Test
    fun drivingBrowseScreen_exposesTheOpenTabsOnApi6Plus_andListFallbackBelowApi6() {
        testCarContext.setHostApiLevel(7)
        val screen = DrivingBrowseScreen(testCarContext, runtime, extension = null)
        val controller = ScreenController(screen)
        controller.moveToState(Lifecycle.State.RESUMED)

        val template = screen.onGetTemplate()
        assertTrue("Expected TabTemplate on CAL API 7", template is TabTemplate)
        val tabTemplate = template as TabTemplate
        // The open build: folders, all tracks, genres (TabTemplate needs at least 2)
        assertEquals(listOf("tab_folders", "tab_all", "tab_genres"), tabTemplate.tabs.map { it.contentId })
        assertNotNull(tabTemplate.tabContents)
        controller.moveToState(Lifecycle.State.DESTROYED)

        // CAL API 5 fallback -> ListTemplate
        testCarContext.setHostApiLevel(5)
        val legacyScreen = DrivingBrowseScreen(testCarContext, runtime, extension = null)
        val legacyController = ScreenController(legacyScreen)
        legacyController.moveToState(Lifecycle.State.RESUMED)
        assertTrue("Expected ListTemplate fallback below CAL API 6", legacyScreen.onGetTemplate() is ListTemplate)
        legacyController.moveToState(Lifecycle.State.DESTROYED)
    }

    @Test
    fun drivingBrowseScreen_putsAnExtensionTabFirstAndLetsItFillItsList() {
        testCarContext.setHostApiLevel(7)
        val extension = object : CarBrowseExtension {
            override fun tab(carContext: CarContext, sectionId: String): Tab? =
                if (sectionId != "x_section") null
                else Tab.Builder().setContentId("x_tab").setTitle("X")
                    .setIcon(CarIcon.APP_ICON).build()

            override fun fillTab(screen: Screen, tabContentId: String, list: ItemList.Builder, maxItems: Int): Boolean {
                if (tabContentId != "x_tab") return false
                list.addItem(Row.Builder().setTitle("from the extension").build())
                return true
            }

            override val changes = MutableStateFlow<Any?>(0)
        }
        val screen = DrivingBrowseScreen(
            testCarContext, runtime, extension, listOf(BrowseSectionProvider { listOf("x_section") })
        )
        val controller = ScreenController(screen)
        controller.moveToState(Lifecycle.State.RESUMED)
        val tabs = (screen.onGetTemplate() as TabTemplate).tabs
        assertEquals(listOf("x_tab", "tab_folders", "tab_all", "tab_genres"), tabs.map { it.contentId })
        controller.moveToState(Lifecycle.State.DESTROYED)

        val list = ItemList.Builder()
        assertTrue(extension.fillTab(screen, "x_tab", list, 12))
        assertEquals(1, list.build().items.size)
        assertFalse(extension.fillTab(screen, "tab_folders", ItemList.Builder(), 12))
    }

    @Test
    fun taoCarSession_routesDefaultToBrowse_andDrivingHandoffToNowPlayingOverBrowse() {
        testCarContext.setHostApiLevel(8)
        val session = TaoCarAppService().onCreateSession(SessionInfo.DEFAULT_SESSION_INFO)
        val controller = SessionController(session, testCarContext, Intent(Intent.ACTION_MAIN))
        controller.moveToState(Lifecycle.State.STARTED)

        val screenManager = testCarContext.getCarService(TestScreenManager::class.java)
        assertTrue(
            "Default CarApp launch should show DrivingBrowseScreen",
            screenManager.top is DrivingBrowseScreen
        )
        controller.moveToState(Lifecycle.State.DESTROYED)

        // Driving handoff intent -> Browse underneath, Now Playing on top
        val handoffContext = TestCarContext.createCarContext(app).apply { setHostApiLevel(8) }
        val handoffIntent = DrivingHandoff.carPlaybackIntent(app)
        val handoffSession = TaoCarSession()
        val handoffController = SessionController(handoffSession, handoffContext, handoffIntent)
        handoffController.moveToState(Lifecycle.State.STARTED)

        val handoffScreens = handoffContext.getCarService(TestScreenManager::class.java)
        assertTrue(
            "Driving handoff should display DrivingPlaybackScreen on top",
            handoffScreens.top is DrivingPlaybackScreen
        )
        assertEquals(2, handoffScreens.screensPushed.size)
        assertTrue(handoffScreens.screensPushed[0] is DrivingBrowseScreen)
        assertTrue(handoffScreens.screensPushed[1] is DrivingPlaybackScreen)
        handoffController.moveToState(Lifecycle.State.DESTROYED)
    }

    @Test
    fun taoCarSession_voiceSearchIntent_opensNowPlayingOverBrowse() {
        testCarContext.setHostApiLevel(8)
        val searchIntent = Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH)
        val session = TaoCarSession()
        val controller = SessionController(session, testCarContext, searchIntent)
        controller.moveToState(Lifecycle.State.STARTED)

        val screenManager = testCarContext.getCarService(TestScreenManager::class.java)
        assertTrue(screenManager.top is DrivingPlaybackScreen)
        controller.moveToState(Lifecycle.State.DESTROYED)
    }

    @Test
    fun drivingHandoff_returnToVisualizer_usesApplicationContextNotCarContext() {
        // Regression test for A16-01: CarContext is bound to CarAppService's private VirtualDisplay,
        // so returnToVisualizer() must launch via applicationContext (or resumed CarAppActivity),
        // never via CarContext.startActivity(...).
        val launchIntent = Intent(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
            setClassName(app.packageName, "${app.packageName}.VisualizerActivity")
        }
        val pm = shadowOf(app.packageManager)
        pm.addResolveInfoForIntent(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(app.packageName),
            ResolveInfo().apply {
                activityInfo = ActivityInfo().apply {
                    packageName = app.packageName
                    name = "${app.packageName}.VisualizerActivity"
                }
            }
        )

        val started = DrivingHandoff.returnToVisualizer(testCarContext)
        assertTrue("returnToVisualizer should succeed", started)
        assertTrue(
            "A16-01 regression: CarContext.startCarApp must NOT be called",
            testCarContext.startCarAppIntents.isEmpty()
        )
        val appStartedIntent = shadowOf(app).nextStartedActivity
        assertNotNull("Expected Application.startActivity to be invoked", appStartedIntent)
        assertEquals(launchIntent.component, appStartedIntent.component)
        assertFalse(
            (appStartedIntent.flags and Intent.FLAG_ACTIVITY_NEW_TASK) == 0
        )
    }
}
