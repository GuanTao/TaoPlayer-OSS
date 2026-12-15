/*
 * Copyright 2026 The TaoPlayer Authors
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

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.car.app.activity.CarAppActivity
import androidx.core.content.pm.PackageInfoCompat
import java.lang.ref.WeakReference

/**
 * Hands the screen to the Car App playback page while the car is moving, and back to the
 * visualizer once it is parked again.
 *
 * The visualizer is not distraction-optimized, so while driving it shows only a static notice
 * (the system's own blocking page closes itself for media apps that opted in to the media center,
 * test plan D-05). The Car App page is distraction-optimized and has playback controls.
 *
 * Not every templates host can run the Car App: the Honda IVI (Android 11) host tops out at Car
 * API 5 and draws a black screen, the Polestar 2 host shows "System requires update" (test plan
 * O-03). Nothing tells the app in advance, so the first handoff on a given host is a trial: if no
 * Car App session comes up within [SESSION_TIMEOUT_MS] while the page stays in front, the host is
 * remembered as unusable and the driver goes back to the visualizer's static notice. The verdict is
 * keyed to the system build and the host version, so an OTA or a host update from Play retries.
 */
object DrivingHandoff {

    /** Set on the Car App launch: return to the visualizer when the car is parked. */
    const val EXTRA_FROM_DRIVING = "com.yantaodi.taoplayer.extra.FROM_DRIVING"

    /** Google's templates host on AAOS; declared in the app manifest's `<queries>`. */
    internal const val TEMPLATES_HOST_PACKAGE = "com.google.android.apps.automotive.templates.host"

    /** First Car App start after boot took ~23 s on the Honda emulator; real head units are faster. */
    internal const val SESSION_TIMEOUT_MS = 45_000L

    private const val TAG = "DrivingHandoff"
    private const val PREFS = "tao_car_handoff"
    private const val KEY_HOST = "host_key"
    private const val KEY_USABLE = "host_usable"

    private val mainHandler = Handler(Looper.getMainLooper())
    private var sessionCheck: Runnable? = null
    private var carAppResumed = false
    private var resumedCarAppActivity: WeakReference<Activity>? = null
    private var lifecycleTracked = false

    fun carPlaybackIntent(context: Context): Intent =
        Intent(context, CarAppActivity::class.java)
            .setAction(TaoCarSession.ACTION_SHOW_MEDIA_PLAYBACK)
            .putExtra(EXTRA_FROM_DRIVING, true)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /**
     * Opens the Car App playback page unless this car's host is known not to run it.
     * Returns false when the handoff was skipped. Main thread only.
     */
    fun handOff(context: Context): Boolean {
        val app = context.applicationContext
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val usable = HostVerdict.forHost(
            storedKey = prefs.getString(KEY_HOST, null),
            storedUsable = prefs.getBoolean(KEY_USABLE, false),
            currentKey = hostKey(app)
        )
        if (usable == false) {
            Log.i(TAG, "Car App does not run on this host; staying on the visualizer")
            return false
        }
        trackCarAppActivity(app)
        app.startActivity(carPlaybackIntent(app))
        if (usable == null) armSessionCheck(app)
        return true
    }

    /** A Car App session reached its first screen: this host runs the Car App. */
    internal fun onCarScreenCreated(context: Context) {
        sessionCheck?.let(mainHandler::removeCallbacks)
        sessionCheck = null
        val app = context.applicationContext
        trackCarAppActivity(app)
        record(app, usable = true)
    }

    /** The app's launcher activity (the visualizer), without naming the app module's class. */
    internal fun visualizerIntent(context: Context): Intent? =
        context.packageManager.getLaunchIntentForPackage(context.packageName)
            ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)

    /**
     * Brings the visualizer back to the front on the physical car display.
     *
     * Never call `carContext.startActivity(...)`: `CarContext` is tied to `CarAppService`'s private
     * virtual display (`FLAG_PRIVATE`), so Android 16 (API 36+) `SafeActivityOptions.checkPermissions`
     * denies starting an Activity onto that virtual `launchDisplayId`. Prefer the resumed
     * `CarAppActivity` (real display + foreground launch privilege) and fall back to
     * `applicationContext`.
     */
    internal fun returnToVisualizer(context: Context): Boolean {
        val app = context.applicationContext
        val visualizer = visualizerIntent(app) ?: return false
        val hostActivity = resumedCarAppActivity?.get()?.takeUnless { it.isFinishing || it.isDestroyed }
        val launcher: Context = hostActivity ?: app
        return runCatching {
            launcher.startActivity(visualizer)
            true
        }.onFailure { err ->
            if (launcher !== app) {
                Log.w(TAG, "Return to visualizer via CarAppActivity failed; retrying via applicationContext", err)
                return runCatching {
                    app.startActivity(visualizer)
                    true
                }.onFailure { fallbackErr ->
                    Log.w(TAG, "Return to visualizer failed", fallbackErr)
                }.getOrDefault(false)
            }
            Log.w(TAG, "Return to visualizer failed", err)
        }.getOrDefault(false)
    }

    private fun armSessionCheck(app: Context) {
        sessionCheck?.let(mainHandler::removeCallbacks)
        val check = Runnable {
            sessionCheck = null
            // The driver left the page (Home, another app): no verdict, the next handoff retries
            if (!HostVerdict.timedOutInFront(carAppResumed)) return@Runnable
            Log.w(TAG, "No Car App session after ${SESSION_TIMEOUT_MS / 1000} s; host marked unusable")
            record(app, usable = false)
            returnToVisualizer(app)
        }
        sessionCheck = check
        mainHandler.postDelayed(check, SESSION_TIMEOUT_MS)
    }

    private fun record(app: Context, usable: Boolean) {
        val key = hostKey(app)
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getString(KEY_HOST, null) == key && prefs.getBoolean(KEY_USABLE, false) == usable) return
        prefs.edit().putString(KEY_HOST, key).putBoolean(KEY_USABLE, usable).apply()
        Log.i(TAG, "Car App host usable=$usable")
    }

    private fun hostKey(context: Context): String {
        val hostVersion = runCatching {
            PackageInfoCompat.getLongVersionCode(
                context.packageManager.getPackageInfo(TEMPLATES_HOST_PACKAGE, 0)
            )
        }.getOrDefault(-1L)
        return "${Build.FINGERPRINT}|$hostVersion"
    }

    private fun trackCarAppActivity(app: Context) {
        if (lifecycleTracked) return
        val application = app as? Application ?: return
        lifecycleTracked = true
        application.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityResumed(activity: Activity) {
                if (activity.isCarAppActivity()) {
                    carAppResumed = true
                    resumedCarAppActivity = WeakReference(activity)
                }
            }

            override fun onActivityPaused(activity: Activity) {
                if (activity.isCarAppActivity()) {
                    carAppResumed = false
                    if (resumedCarAppActivity?.get() === activity) {
                        resumedCarAppActivity = null
                    }
                }
            }

            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
            override fun onActivityStarted(activity: Activity) = Unit
            override fun onActivityStopped(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        })
    }
}

// CarAppActivity's superclass is not on this module's compile classpath, so `is` cannot be used
private fun Activity.isCarAppActivity(): Boolean = javaClass.name == CarAppActivity::class.java.name

/** Pure decisions behind [DrivingHandoff], unit tested. */
internal object HostVerdict {

    /** true / false: known usable / unusable; null: not tried on this host yet. */
    fun forHost(storedKey: String?, storedUsable: Boolean, currentKey: String): Boolean? =
        if (storedKey == currentKey) storedUsable else null

    /** Only a page that stayed in front without a session condemns the host. */
    fun timedOutInFront(carAppResumed: Boolean): Boolean = carAppResumed
}
