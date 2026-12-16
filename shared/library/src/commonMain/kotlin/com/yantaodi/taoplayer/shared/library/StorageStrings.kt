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
 * User-visible storage status texts. [English] is the default (unit tests, platforms without
 * translations); Android installs its string-resource implementation so the app follows the system
 * language.
 */
interface StorageStrings {
    fun usbDevice(): String
    fun usbHandshaking(): String
    fun usbAllowPrompt(): String
    fun usbPermissionDenied(): String
    fun usbMounting(): String
    fun usbLoadedFromCache(count: Int): String
    fun usbMountedScanning(fileSystem: String): String
    fun exfatGuidance(): String
    fun rescanning(): String
    fun indexing(count: Int): String
    fun usbReady(count: Int): String
    fun usbNotInserted(): String
    fun usbDetached(): String
    fun localLibrary(): String
    fun localReady(count: Int): String
    fun demoDefault(): String
    fun storageTaskError(detail: String): String
    fun usbWaitingPermissionDemo(): String
    fun usbNotFound(): String
    fun needAudioPermission(): String
    fun localEmpty(): String
    fun switchedToDemo(): String
    fun unsupportedFileSystem(): String
    fun usbMountFailed(): String
    fun scanInterrupted(detail: String): String
    fun usbRemovedDemo(): String
    fun cannotRequestUsbPermission(): String

    object English : StorageStrings {
        private fun tracks(count: Int) = if (count == 1) "1 track" else "$count tracks"
        override fun usbDevice() = "USB storage"
        override fun usbHandshaking() = "USB device found, connecting…"
        override fun usbAllowPrompt() = "Allow TaoPlayer to access the USB music drive in the system dialog"
        override fun usbPermissionDenied() = "USB access was not granted. Tap to try again, or unplug and reconnect the drive"
        override fun usbMounting() = "Mounting the FAT32 partition…"
        override fun usbLoadedFromCache(count: Int) = "Loaded ${tracks(count)} from cache, checking for changes…"
        override fun usbMountedScanning(fileSystem: String) = "$fileSystem mounted, scanning for audio files…"
        override fun exfatGuidance() =
            "This drive may be formatted as exFAT or NTFS. For reliable playback on every car, TaoPlayer reads USB drives directly and needs FAT32. If your car mounts the drive itself, you can also try \"Car local storage\"."
        override fun rescanning() = "Rescanning the library. Playback continues…"
        override fun indexing(count: Int) = "Indexing: ${tracks(count)} found"
        override fun usbReady(count: Int) = "Ready · ${tracks(count)}"
        override fun usbNotInserted() = "No USB drive"
        override fun usbDetached() = "USB drive removed. Your place is saved"
        override fun localLibrary() = "Car local storage"
        override fun localReady(count: Int) = "Local storage ready · ${tracks(count)}"
        override fun demoDefault() = "No music found on external storage. Playing the built-in demo tracks"
        override fun storageTaskError(detail: String) = "Storage error: $detail"
        override fun usbWaitingPermissionDemo() = "USB device found, waiting for access (playing the built-in demo tracks)"
        override fun usbNotFound() = "No USB storage device connected"
        override fun needAudioPermission() = "Allow access to music and audio to scan the car's local music"
        override fun localEmpty() = "No audio files in the car's local storage. Still playing the demo tracks"
        override fun switchedToDemo() = "Switched to the built-in demo tracks"
        override fun unsupportedFileSystem() = "Unsupported USB file system"
        override fun usbMountFailed() = "Could not mount the USB drive. Try again"
        override fun scanInterrupted(detail: String) = "Scan interrupted: $detail"
        override fun usbRemovedDemo() = "USB drive removed. Switched to the built-in demo tracks"
        override fun cannotRequestUsbPermission() = "Could not request USB access. Unplug and reconnect the drive"
    }
}
