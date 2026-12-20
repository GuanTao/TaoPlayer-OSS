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

pluginManagement {
    includeBuild("build-logic")
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}
plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "TaoPlayer-OSS"

// Open-source core (Apache 2.0; FFmpeg and its ports in codec:ffmpeg-android are LGPL 2.1+).
// See docs/ARCHITECTURE.md.
include(":shared:foundation")
include(":shared:model")
include(":shared:database")
include(":shared:settings")
include(":shared:library")
include(":shared:playback")
include(":shared:audio-signal")
include(":platform:android-storage")
include(":platform:android-media")
include(":platform:android-car")
include(":codec:ffmpeg-android")
// iOS platform layer (Kotlin, iOS targets only), see docs/IOS.md
include(":platform:ios-media")
include(":feature:visualizer")
// Reference app: the AAOS player built from the modules above
include(":apps:reference")
include(":apps:mobile")
// The TaoShared framework that the iOS app (apps/ios, an Xcode project) links
include(":apps:ios-shared")
