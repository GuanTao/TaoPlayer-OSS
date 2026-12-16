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

// FFmpeg decoders for formats the platform has no decoder for (ALAC, APE, WMA), plus the APE
// and ASF (WMA) extractors Media3 lacks. FFmpeg itself is prebuilt (build_ffmpeg.sh, LGPL).
android {
    namespace = "com.yantaodi.taoplayer.core.ffmpeg"

    // FATE samples for CodecDecodeTest, downloaded by fetch_test_samples.sh (not committed)
    sourceSets["androidTest"].assets.directories.add("build/codec-samples")

    ndkVersion = "28.2.13676358"
    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
        }
    }
}

dependencies {
    implementation(libs.androidx.media3.exoplayer)
    implementation(libs.androidx.media3.common)
    implementation(libs.androidx.core.ktx)

    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.test.runner)
}
