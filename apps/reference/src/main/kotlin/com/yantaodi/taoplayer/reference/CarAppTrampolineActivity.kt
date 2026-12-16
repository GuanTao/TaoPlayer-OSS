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
import android.content.Intent
import android.os.Bundle
import androidx.car.app.activity.CarAppActivity

/**
 * Car App Library media trampoline: disabled in the manifest and enabled by hosts that run media
 * templates (`CalMediaActivityComponent` on the media library service); it forwards to
 * [CarAppActivity]. Older hosts keep using the media library service. Same as the full app's.
 */
class CarAppTrampolineActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val forward = Intent(this, CarAppActivity::class.java).apply {
            action = intent?.action
            data = intent?.data
            intent?.extras?.let { putExtras(it) }
        }
        startActivity(forward)
        finish()
    }
}
