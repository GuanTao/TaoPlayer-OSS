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

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

// Phone app for Android Auto: the open core on a phone. Android Auto draws the Car App templates
// (TaoCarAppService) and talks to TaoMediaLibraryService; the phone itself shows the library and a
// player with the aurora of feature:visualizer (the car screen takes templates only). No AAOS
// parts (no automotive features, Car App activity or USB forwarding), and its own application id,
// so it installs next to the AAOS reference app.
android {
    namespace = "com.yantaodi.taoplayer.mobile"

    packaging {
        jniLibs {
            // libaums' prebuilts are 4 KB aligned and unused (libtaousbioctl.so instead)
            excludes += setOf("**/libusb-lib.so", "**/liberrno-lib.so")
        }
    }
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.yantaodi.taoplayer.oss.mobile"
        minSdk = 29
        targetSdk = 37
        versionCode = 1
        versionName = "1.1.0-dev"
    }

    buildFeatures {
        compose = true
    }

    buildTypes {
        release {
            optimization {
                enable = true
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
}

dependencies {
    // Open modules only.
    implementation(project(":shared:model"))
    implementation(project(":platform:android-storage"))
    implementation(project(":platform:android-media"))
    implementation(project(":platform:android-car"))
    implementation(project(":feature:visualizer"))

    implementation(libs.androidx.car.app)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.media3.session)
    implementation(libs.kotlinx.coroutines.android)
}
