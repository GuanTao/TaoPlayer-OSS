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

// Open-source reference app: the AAOS player built from the open modules. It shows
// what the open core does on its own: built-in demo tracks, local music, USB drives, the media
// center browse tree (3 tabs), the Car App, voice search, resume and the parked visualizer stage
// (with no stage extension). Own application id, so it installs next to other builds.
android {
    namespace = "com.yantaodi.taoplayer.reference"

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
        applicationId = "com.yantaodi.taoplayer.oss"
        minSdk = 29
        targetSdk = 37
        versionCode = 1
        versionName = "0.1.0-oss"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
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
    implementation(libs.androidx.car.app.automotive)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.material)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.media3.session)
    implementation(libs.kotlinx.coroutines.android)

    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.media.compat)
}
