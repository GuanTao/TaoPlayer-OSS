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

package com.yantaodi.taoplayer.core.storage

import android.util.Log
import com.yantaodi.taoplayer.shared.foundation.TaoLog

/**
 * Sends shared-code logging ([TaoLog]) to logcat with the caller's tag and level, as the code did
 * with `android.util.Log` before it moved to common code. Installed by [TaoStorageCoordinator],
 * which every app path creates first.
 */
internal object LogcatSink : TaoLog.Sink {
    override fun log(level: TaoLog.Level, tag: String, message: String, throwable: Throwable?) {
        when (level) {
            TaoLog.Level.DEBUG -> Log.d(tag, message, throwable)
            TaoLog.Level.INFO -> Log.i(tag, message, throwable)
            TaoLog.Level.WARN -> Log.w(tag, message, throwable)
            TaoLog.Level.ERROR -> Log.e(tag, message, throwable)
        }
    }
}
