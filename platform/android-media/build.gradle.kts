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
    alias(libs.plugins.taoplayer.android.library)
}

android {
    namespace = "com.yantaodi.taoplayer.core.playback"
}

dependencies {
    api(project(":shared:model"))
    api(project(":shared:audio-signal"))
    implementation(project(":shared:foundation"))
    api(project(":shared:playback"))
    implementation(project(":shared:settings"))
    api(project(":platform:android-storage"))

    implementation(libs.androidx.core.ktx)
    // Android DataStore factory + SharedPreferencesMigration for the common settings (TaoPreferenceStores)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.media3.exoplayer)
    implementation(project(":codec:ffmpeg-android"))
    implementation(libs.androidx.media3.session)
    implementation(libs.androidx.media3.common)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.coroutines.guava)

    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.test.runner)
}
