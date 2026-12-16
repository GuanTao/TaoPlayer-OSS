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

package com.yantaodi.taoplayer.reference

import android.app.Activity
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Bundle
import android.util.Log
import androidx.core.content.IntentCompat
import com.yantaodi.taoplayer.core.playback.TaoPlaybackRuntime
import com.yantaodi.taoplayer.core.storage.TaoStorageCoordinator

/**
 * Translucent activity for `USB_DEVICE_ATTACHED`: hands the drive to [TaoStorageCoordinator] and
 * finishes at once, without UI. Same as the full app's.
 */
class UsbAttachForwardActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        try {
            // The playback runtime must exist before storage publishes tracks
            TaoPlaybackRuntime.getInstance(this)
            // Exported activity: the extra may be missing or malformed
            val device: UsbDevice? = intent?.let {
                IntentCompat.getParcelableExtra(it, UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
            }
            if (device != null) {
                TaoStorageCoordinator.getInstance(this).onUsbDeviceAttached(device)
            }
        } catch (e: Exception) {
            Log.e("TaoUsbForward", "Failed to forward USB attach", e)
        } finally {
            finish()
        }
    }
}
