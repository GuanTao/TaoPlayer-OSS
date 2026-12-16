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

package com.yantaodi.taoplayer.shared.foundation

import kotlin.concurrent.Volatile

/**
 * Logging for shared code (replaces `android.util.Log` / `System.err`). Platforms may install a
 * [Sink] (e.g. logcat on Android); until then [defaultSink] writes warnings and errors to the
 * platform's standard error and drops debug / info.
 */
object TaoLog {

    enum class Level { DEBUG, INFO, WARN, ERROR }

    fun interface Sink {
        fun log(level: Level, tag: String, message: String, throwable: Throwable?)
    }

    @Volatile
    var sink: Sink = defaultSink()

    fun d(tag: String, message: String) = sink.log(Level.DEBUG, tag, message, null)
    fun i(tag: String, message: String) = sink.log(Level.INFO, tag, message, null)
    fun w(tag: String, message: String, throwable: Throwable? = null) = sink.log(Level.WARN, tag, message, throwable)
    fun e(tag: String, message: String, throwable: Throwable? = null) = sink.log(Level.ERROR, tag, message, throwable)
}

/** Writes WARN / ERROR lines to standard error ("$tag: $message"); drops DEBUG / INFO. */
internal expect fun defaultSink(): TaoLog.Sink
