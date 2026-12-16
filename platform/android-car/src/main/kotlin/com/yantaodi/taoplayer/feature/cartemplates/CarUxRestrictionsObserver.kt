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

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.Closeable
import java.lang.reflect.Proxy

/**
 * Reflection-safe AAOS `CarUxRestrictionsManager` observer (ADR-04).
 *
 * Works natively on AAOS vehicles that expose `android.car.Car` (requires the optional
 * `<uses-library android:name="android.car">` in the manifest), while degrading safely to
 * `isDrivingRestricted = false` on non-AAOS emulators/tablets without throwing `NoClassDefFoundError`.
 *
 * Used as a secondary Park-to-Drive safety guard so `VisualizerActivity` immediately pauses OpenGL
 * rendering when `isRequiresDistractionOptimization` becomes `true`, while audio in
 * `TaoMediaLibraryService` continues uninterrupted.
 *
 * Binding starts on a background thread and does not wait for the car service: while it is still
 * starting (cold boot / ignition) that could take seconds, an ANR risk on the main thread. The
 * listener is registered when the service reports ready, and again after a car service restart.
 */
class CarUxRestrictionsObserver(context: Context) : Closeable {

    private companion object {
        const val TAG = "TaoCarUxGuard"
        const val CAR_CLASS = "android.car.Car"
        const val UX_MANAGER_CLASS = "android.car.drivingstate.CarUxRestrictionsManager"
        const val UX_LISTENER_CLASS =
            "android.car.drivingstate.CarUxRestrictionsManager\$OnUxRestrictionsChangedListener"
        const val CAR_LIFECYCLE_LISTENER_CLASS = "android.car.Car\$CarServiceLifecycleListener"
    }

    private val _isDrivingRestricted = MutableStateFlow(false)
    val isDrivingRestricted: StateFlow<Boolean> = _isDrivingRestricted.asStateFlow()

    private val _isBound = MutableStateFlow(false)

    /**
     * True once [isDrivingRestricted] reflects the car's real state. Before that it holds the
     * default `false`, which must not be read as "parked": binding can take seconds (9 s seen right
     * after a car service restart).
     */
    val isBound: StateFlow<Boolean> = _isBound.asStateFlow()

    private val lock = Any()
    private var closed = false
    private var carInstance: Any? = null
    private var uxManagerInstance: Any? = null
    private var handlerThread: HandlerThread? = null
    private var worker: Handler? = null

    init {
        val appContext = context.applicationContext
        val isAutomotive = runCatching {
            appContext.packageManager.hasSystemFeature(PackageManager.FEATURE_AUTOMOTIVE)
        }.getOrDefault(false)
        if (isAutomotive) {
            Thread({ bindCarUxRestrictions(appContext) }, "TaoCarUxBind").apply {
                isDaemon = true
                start()
            }
        }
    }

    private fun bindCarUxRestrictions(appContext: Context) {
        // Throwable, not Exception: a missing platform library surfaces as NoClassDefFoundError /
        // LinkageError, which runCatching would also catch but must never escape this thread.
        try {
            val carClass = Class.forName(CAR_CLASS)
            val thread = HandlerThread("TaoCarUx").apply { start() }
            synchronized(lock) {
                if (closed) {
                    thread.quit()
                    return
                }
                handlerThread = thread
                worker = Handler(thread.looper)
            }
            // Never the plain createCar(Context): a client connected without a lifecycle listener
            // or ServiceConnection is KILLED by the car library when the car service crashes
            // (seen on the emulator when the watchdog restarted the vehicle HAL: the music stopped
            // and the app came back on the demo library). With one, the client is told the service
            // went away and came back, and registers its listener again.
            val car = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                createCarWithLifecycleListener(appContext, carClass)
            } else {
                createCarWithServiceConnection(appContext, carClass)
            } ?: return
            synchronized(lock) {
                if (closed) {
                    // Activity already destroyed while we were binding: do not leak the connection
                    disconnectQuietly(car)
                    return
                }
                carInstance = car
            }
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) carClass.getMethod("connect").invoke(car)
        } catch (t: Throwable) {
            Log.w(TAG, "CarUxRestrictionsManager unavailable on this host: $t")
        }
    }

    /** API 30+: the listener is told (car, ready) on connect, on a car service crash and on reconnect. */
    private fun createCarWithLifecycleListener(appContext: Context, carClass: Class<*>): Any? {
        val listenerInterface = Class.forName(CAR_LIFECYCLE_LISTENER_CLASS)
        val handler = synchronized(lock) { worker } ?: return null
        val listener = Proxy.newProxyInstance(listenerInterface.classLoader, arrayOf(listenerInterface)) { proxy, method, args ->
            when (method.name) {
                "onLifecycleChanged" -> {
                    // The Car comes with the call: with DO_NOT_WAIT it may arrive before createCar returns
                    val car = args?.getOrNull(0)
                    val ready = args?.getOrNull(1) as? Boolean ?: false
                    if (car != null) onCarLifecycleChanged(car, ready)
                    null
                }
                else -> objectMethod(proxy, method.name, args, "TaoCarLifecycleListener")
            }
        }
        val doNotWait = carClass.getField("CAR_WAIT_TIMEOUT_DO_NOT_WAIT").getLong(null)
        return carClass.getMethod(
            "createCar", Context::class.java, Handler::class.java, Long::class.javaPrimitiveType, listenerInterface
        ).invoke(null, appContext, handler, doNotWait, listener)
    }

    /** API 29: createCar(Context, ServiceConnection) + connect(); callbacks on the main thread. */
    private fun createCarWithServiceConnection(appContext: Context, carClass: Class<*>): Any? {
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
                synchronized(lock) { carInstance }?.let { onCarLifecycleChanged(it, true) }
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                val car = synchronized(lock) { carInstance } ?: return
                onCarLifecycleChanged(car, false)
                // Bind again for when the car service has restarted
                runCatching { carClass.getMethod("connect").invoke(car) }
            }
        }
        return carClass.getMethod("createCar", Context::class.java, ServiceConnection::class.java)
            .invoke(null, appContext, connection)
    }

    /**
     * Called on the main thread whatever handler createCar was given (seen on API 33). The manager
     * calls are binder calls into a car service that may have just restarted and answer slowly:
     * made on the main thread, they caused an ANR. Hand them to the worker thread.
     */
    private fun onCarLifecycleChanged(car: Any, ready: Boolean) {
        val handler = synchronized(lock) { worker } ?: return
        handler.post { handleCarLifecycle(car, ready) }
    }

    private fun handleCarLifecycle(car: Any, ready: Boolean) {
        if (!ready) {
            // The manager died with the service. Keep the last restriction state until the service
            // is back: flipping to "parked" while driving would be the unsafe direction.
            synchronized(lock) { uxManagerInstance = null }
            Log.w(TAG, "Car service disconnected; waiting for it to come back")
            return
        }
        try {
            registerUxListener(car)
        } catch (t: Throwable) {
            Log.w(TAG, "Registering the UX restrictions listener failed: $t")
        }
    }

    private fun registerUxListener(car: Any) {
        val carClass = car.javaClass
        val serviceKey = Class.forName(CAR_CLASS).getField("CAR_UX_RESTRICTION_SERVICE").get(null) as String
        val manager = carClass.getMethod("getCarManager", String::class.java).invoke(car, serviceKey) ?: return

        val managerClass = Class.forName(UX_MANAGER_CLASS)
        val listenerInterface = Class.forName(UX_LISTENER_CLASS)
        val proxyListener = Proxy.newProxyInstance(
            listenerInterface.classLoader,
            arrayOf(listenerInterface)
        ) { proxy, method, args ->
            when (method.name) {
                "onUxRestrictionsChanged" -> {
                    if (!args.isNullOrEmpty()) updateRestrictionState(args[0])
                    null
                }
                else -> objectMethod(proxy, method.name, args, "TaoCarUxRestrictionsListener")
            }
        }

        synchronized(lock) {
            if (closed) return
            uxManagerInstance = manager
            managerClass.getMethod("registerListener", listenerInterface).invoke(manager, proxyListener)
        }

        val current = managerClass.getMethod("getCurrentCarUxRestrictions").invoke(manager)
        updateRestrictionState(current)
        _isBound.value = true
        Log.i(TAG, "Bound to AAOS CarUxRestrictionsManager on ${Thread.currentThread().name}")
    }

    /**
     * java.lang.Object methods of a reflection proxy must return non-null primitives, otherwise any
     * hashCode()/equals() call by the framework (listener maps, logging) throws NPE.
     */
    private fun objectMethod(proxy: Any, name: String, args: Array<out Any?>?, label: String): Any? = when (name) {
        "hashCode" -> System.identityHashCode(proxy)
        "equals" -> proxy === args?.getOrNull(0)
        "toString" -> label
        else -> null
    }

    private fun updateRestrictionState(restrictions: Any?) {
        if (restrictions == null) return
        val restricted = runCatching {
            val method = restrictions.javaClass.getMethod("isRequiresDistractionOptimization")
            method.invoke(restrictions) as? Boolean ?: false
        }.getOrDefault(false)
        // MutableStateFlow is thread-safe; callbacks may arrive on the main or a binder thread
        _isDrivingRestricted.value = restricted
    }

    private fun disconnectQuietly(car: Any) {
        runCatching { car.javaClass.getMethod("disconnect").invoke(car) }
    }

    override fun close() {
        val manager: Any?
        val car: Any?
        synchronized(lock) {
            if (closed) return
            closed = true
            manager = uxManagerInstance
            car = carInstance
            uxManagerInstance = null
            carInstance = null
        }
        val thread: HandlerThread?
        synchronized(lock) {
            thread = handlerThread
            handlerThread = null
            worker = null
        }
        runCatching { manager?.let { it.javaClass.getMethod("unregisterListener").invoke(it) } }
        car?.let { disconnectQuietly(it) }
        thread?.quitSafely()
    }
}
