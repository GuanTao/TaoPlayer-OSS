# Copyright 2021 The Android Open Source Project
# Modifications Copyright 2026 Yantao Digital Intelligence Inc
#
# Licensed under the Apache License, Version 2.0 (the "License");
# you may not use this file except in compliance with the License.
# You may obtain a copy of the License at
#
#      http://www.apache.org/licenses/LICENSE-2.0
#
# Unless required by applicable law or agreed to in writing, software
# distributed under the License is distributed on an "AS IS" BASIS,
# WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
# See the License for the specific language governing permissions and
# limitations under the License.

# JNI bridge to the prebuilt LGPL FFmpeg shared libraries in ../../../ffmpeg-android
# (rebuild them with codec/ffmpeg-android/build_ffmpeg.sh). Based on Media3's decoder_ffmpeg CMakeLists.
cmake_minimum_required(VERSION 3.22.1)
set(CMAKE_CXX_STANDARD 11)
project(ffmpegJNI C CXX)

set(ffmpeg_dir "${CMAKE_CURRENT_SOURCE_DIR}/../../../ffmpeg-android")

# Imported shared libraries are packaged into the APK by AGP next to libffmpegJNI.so
foreach(lib avutil swresample avcodec)
    add_library(${lib} SHARED IMPORTED)
    set_target_properties(${lib} PROPERTIES IMPORTED_LOCATION "${ffmpeg_dir}/${ANDROID_ABI}/lib${lib}.so")
endforeach()

include_directories("${ffmpeg_dir}/include")
find_library(android_log_lib log)

add_library(ffmpegJNI SHARED ffmpeg_jni.cc)
set_target_properties(ffmpegJNI PROPERTIES CXX_VISIBILITY_PRESET hidden VISIBILITY_INLINES_HIDDEN ON)
target_link_libraries(ffmpegJNI PRIVATE android swresample avcodec avutil ${android_log_lib})
# 16 KB pages (Android 15+)
target_link_options(ffmpegJNI PRIVATE "-Wl,-z,max-page-size=16384")
