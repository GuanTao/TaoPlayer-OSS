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

import platform.Foundation.NSApplicationSupportDirectory
import platform.Foundation.NSDocumentDirectory
import platform.Foundation.NSFileManager
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSURL
import platform.Foundation.NSUserDomainMask

/**
 * The app's folders. The container path changes when the app is updated or reinstalled, so nothing
 * stores absolute paths: tracks in Documents are kept as `tao-docs:/<relative path>` and resolved
 * here at play time.
 */
object IosPaths {
    /** Scheme of tracks in the app's Documents folder; the rest of the URI is the relative path. */
    const val DOCS_SCHEME = "tao-docs:"

    /** The Documents folder (shown in the Files app and in Finder). */
    fun documents(): String = directory(NSDocumentDirectory)

    /** Application Support, created on first use: the database lives here. */
    fun applicationSupport(): String {
        val path = directory(NSApplicationSupportDirectory)
        NSFileManager.defaultManager.createDirectoryAtPath(
            path,
            withIntermediateDirectories = true,
            attributes = null,
            error = null
        )
        return path
    }

    fun databasePath(): String = applicationSupport() + "/tao_media.db"

    /** `tao-docs:/<relative path>` for a path relative to Documents (with a leading slash). */
    fun docsUri(relativePath: String): String = DOCS_SCHEME + relativePath

    /** The file URL of a track URI, or null when it is not one this app can open. */
    fun resolve(uri: String): NSURL? = when {
        uri.startsWith(DOCS_SCHEME) -> NSURL.fileURLWithPath(documents() + uri.removePrefix(DOCS_SCHEME))
        uri.startsWith("file:") -> NSURL.URLWithString(uri)
        else -> null
    }

    private fun directory(kind: ULong): String =
        NSSearchPathForDirectoriesInDomains(kind, NSUserDomainMask, true).first() as String
}
