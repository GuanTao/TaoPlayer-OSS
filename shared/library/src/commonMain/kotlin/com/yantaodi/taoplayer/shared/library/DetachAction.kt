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

enum class DetachAction {
    /** Not the device we use (e.g. the idle one of two drives). */
    IGNORE,
    /** Our mounted device, but USB is no longer the active source: just release the mount. */
    RELEASE_QUIETLY,
    /** The device behind the active USB source: unmount, report detach, fall back to local / demo. */
    FALLBACK
}

/**
 * What a USB detach means for us.
 * - A mounted volume is decisive for WHICH device matters: only its own device.
 * - Otherwise a device being mounted (or awaiting permission for mounting) is decisive.
 * - With nothing mounted or in flight, react only if USB is the active source (e.g. the drive that
 *   was waiting for permission got pulled), so the UI can fall back to local / demo.
 * A relevant detach only falls back while USB is the active source; a drive left mounted after the
 * user switched to local / demo is released quietly. (A mount in flight always has USB as the
 * active source, since UsbAttached / UsbMounting set it.)
 */
fun decideDetachAction(
    detachedDeviceId: Int,
    mountedDeviceId: Int?,
    activeDeviceId: Int?,
    usbIsActiveSource: Boolean
): DetachAction {
    val ours = when {
        mountedDeviceId != null -> mountedDeviceId == detachedDeviceId
        activeDeviceId != null -> activeDeviceId == detachedDeviceId
        else -> usbIsActiveSource
    }
    return when {
        !ours -> DetachAction.IGNORE
        usbIsActiveSource -> DetachAction.FALLBACK
        else -> DetachAction.RELEASE_QUIETLY
    }
}
