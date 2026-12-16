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

import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.kotlin.dsl.configure
import org.gradle.kotlin.dsl.getByName
import org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension
import org.jetbrains.kotlin.gradle.plugin.KotlinSourceSet

/**
 * Kotlin Multiplatform library without Android APIs.
 *
 * Targets: `jvm` (consumed by the Android modules and the AAOS app, exactly like the former
 * plain Kotlin/JVM modules) and the two iOS device / simulator targets. iOS klibs are
 * cross-compiled on non-Mac hosts; linking a framework needs a Mac.
 *
 * Modules that need Android APIs get a separate convention with an Android target.
 */
class KmpLibraryConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) = with(target) {
        pluginManager.apply("org.jetbrains.kotlin.multiplatform")
        extensions.configure<KotlinMultiplatformExtension> {
            jvmToolchain(TaoBuild.JVM_TOOLCHAIN)
            jvm()
            iosArm64()
            iosSimulatorArm64()

            sourceSets.getByName<KotlinSourceSet>("commonTest").dependencies {
                implementation(kotlin("test"))
            }
        }
    }
}
