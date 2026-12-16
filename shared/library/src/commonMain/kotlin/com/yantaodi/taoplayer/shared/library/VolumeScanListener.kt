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

package com.yantaodi.taoplayer.shared.library

/**
 * Told about every complete scan of a volume (USB drive, the head unit's own index, the built-in
 * demo tracks), before that library is published. The closed version keeps its per-track history
 * in step with the drive here: first-seen dates for new tracks, history of deleted files dropped
 * (docs/ARCHITECTURE.md, extension point 9).
 *
 * Called on the library's IO dispatcher. A failure is logged and does not stop the library from
 * being published.
 */
fun interface VolumeScanListener {
    suspend fun onVolumeScanned(volumeId: String, trackIds: Set<String>, nowMs: Long)
}
