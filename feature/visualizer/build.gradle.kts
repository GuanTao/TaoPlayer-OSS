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

// The parked stage: Kotlin Multiplatform with Compose Multiplatform. commonMain holds what
// iOS will share (palette sources, the extension slots, labels, strings as composeResources);
// androidMain holds the Activity, the OpenGL renderer and what still needs Android APIs.
plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.kotlin.multiplatform.library)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.compose.multiplatform)
}

kotlin {
    jvmToolchain(11)

    android {
        namespace = "com.yantaodi.taoplayer.feature.visualizer"
        compileSdk = 37
        minSdk = 29
        // res/: the license texts and the Activity's two strings (composeResources are separate)
        androidResources {
            enable = true
        }
        withHostTest {}
        optimization {
            consumerKeepRules.publish = true
            consumerKeepRules.files.add(project.file("consumer-rules.pro"))
        }
    }
    iosArm64()
    iosSimulatorArm64()

    sourceSets {
        commonMain.dependencies {
            implementation(project(":shared:model"))
            implementation(project(":shared:foundation"))
            implementation(project(":shared:audio-signal"))
            implementation(libs.cmp.runtime)
            implementation(libs.cmp.foundation)
            implementation(libs.cmp.ui)
            implementation(libs.cmp.ui.backhandler)
            implementation(libs.cmp.material3)
            implementation(libs.cmp.material.icons.extended)
            implementation(libs.cmp.components.resources)
            implementation(libs.kotlinx.coroutines.core)
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
        }
        androidMain.dependencies {
            implementation(project(":platform:android-storage"))
            // api: extensions implement StageExtension against the runtime's types
            api(project(":platform:android-media"))
            // VisualizerHostActivity: driving restrictions and the hand-off to the Car App page
            implementation(project(":platform:android-car"))

            implementation(libs.androidx.core.ktx)
            implementation(project.dependencies.platform(libs.androidx.compose.bom))
            implementation(libs.androidx.compose.ui)
            implementation(libs.androidx.compose.ui.graphics)
            implementation(libs.androidx.compose.ui.tooling.preview)
            implementation(libs.androidx.compose.material3)
            implementation(libs.androidx.compose.material.icons.extended)
            implementation(libs.androidx.lifecycle.runtime.compose)
            implementation(libs.androidx.lifecycle.viewmodel.compose)
            implementation(libs.androidx.activity.compose)
            implementation(libs.androidx.media3.session)
            implementation(libs.androidx.datastore.preferences)
            implementation(libs.androidx.palette.ktx)
            implementation(libs.kotlinx.coroutines.android)
        }
    }
}

compose.resources {
    // Internal Res class in the module's own package; other modules keep their own strings
    packageOfResClass = "com.yantaodi.taoplayer.feature.visualizer.resources"
    publicResClass = false
    generateResClass = always
}
