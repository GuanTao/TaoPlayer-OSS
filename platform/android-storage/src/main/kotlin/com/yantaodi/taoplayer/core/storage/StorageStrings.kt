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

import android.content.Context
import com.yantaodi.taoplayer.shared.library.StorageStrings

/** [StorageStrings] from this module's string resources (the system language). */
class ResourceStorageStrings(context: Context) : StorageStrings {
    private val res = context.applicationContext.resources
    private fun s(id: Int, vararg args: Any) = res.getString(id, *args)
    private fun p(id: Int, count: Int) = res.getQuantityString(id, count, count)

    override fun usbDevice() = s(R.string.storage_usb_device)
    override fun usbHandshaking() = s(R.string.storage_usb_handshaking)
    override fun usbAllowPrompt() = s(R.string.storage_usb_allow_prompt)
    override fun usbPermissionDenied() = s(R.string.storage_usb_permission_denied)
    override fun usbMounting() = s(R.string.storage_usb_mounting)
    override fun usbLoadedFromCache(count: Int) = p(R.plurals.storage_usb_loaded_from_cache, count)
    override fun usbMountedScanning(fileSystem: String) = s(R.string.storage_usb_mounted_scanning, fileSystem)
    override fun exfatGuidance() = s(R.string.storage_exfat_guidance)
    override fun rescanning() = s(R.string.storage_rescanning)
    override fun indexing(count: Int) = p(R.plurals.storage_indexing, count)
    override fun usbReady(count: Int) = p(R.plurals.storage_usb_ready, count)
    override fun usbNotInserted() = s(R.string.storage_usb_not_inserted)
    override fun usbDetached() = s(R.string.storage_usb_detached)
    override fun localLibrary() = s(R.string.storage_local_library)
    override fun localReady(count: Int) = p(R.plurals.storage_local_ready, count)
    override fun demoDefault() = s(R.string.storage_demo_default)
    override fun storageTaskError(detail: String) = s(R.string.storage_task_error, detail)
    override fun usbWaitingPermissionDemo() = s(R.string.storage_usb_waiting_permission_demo)
    override fun usbNotFound() = s(R.string.storage_usb_not_found)
    override fun needAudioPermission() = s(R.string.storage_need_audio_permission)
    override fun localEmpty() = s(R.string.storage_local_empty)
    override fun switchedToDemo() = s(R.string.storage_switched_to_demo)
    override fun unsupportedFileSystem() = s(R.string.storage_unsupported_fs)
    override fun usbMountFailed() = s(R.string.storage_usb_mount_failed)
    override fun scanInterrupted(detail: String) = s(R.string.storage_scan_interrupted, detail)
    override fun usbRemovedDemo() = s(R.string.storage_usb_removed_demo)
    override fun cannotRequestUsbPermission() = s(R.string.storage_cannot_request_usb_permission)
}
