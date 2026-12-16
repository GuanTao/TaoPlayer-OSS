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

// Open-source music library logic (docs/ARCHITECTURE.md): LibraryRepository (source
// switching, resume points, startup restore, USB permission and detach flow), the storage state
// machine and its texts, source-job exclusivity, USB detach rules, MP4 codec sniffing. Platform
// sources (USB direct read, MediaStore) live in platform:android-storage.
plugins {
    alias(libs.plugins.taoplayer.kmp.library)
}

kotlin {
    sourceSets {
        commonMain.dependencies {
            api(project(":shared:model"))
            api(project(":shared:database"))
            implementation(project(":shared:foundation"))
            api(libs.kotlinx.coroutines.core)
        }
        jvmTest.dependencies {
            implementation(libs.androidx.sqlite.bundled)
        }
    }
}
