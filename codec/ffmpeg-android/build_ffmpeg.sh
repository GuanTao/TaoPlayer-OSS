#!/bin/bash
# Copyright 2026 Yantao Digital Intelligence Inc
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
#
# Builds the minimal FFmpeg used by :codec:ffmpeg-android (decoders only, no demuxers) as shared
# libraries for the four Android ABIs, into codec/ffmpeg-android/ffmpeg-android/:
#   include/        headers (from the arm64 build; the API is the same for every ABI)
#   <abi>/lib*.so   libavutil, libswresample, libavcodec
#
# Shared, not static: FFmpeg is LGPL, and keeping it in its own .so files lets anyone swap in
# their own build. Only LGPL code is enabled (no --enable-gpl / --enable-nonfree).
#
# Usage: build_ffmpeg.sh <ffmpeg source dir> [ndk dir]
#   FFmpeg n7.1.1:  git clone --depth 1 --branch n7.1.1 https://github.com/FFmpeg/FFmpeg.git
#   NDK on Linux / WSL: https://dl.google.com/android/repository/android-ndk-r28c-linux.zip
# Based on Media3's libraries/decoder_ffmpeg/src/main/jni/build_ffmpeg.sh (Apache 2.0).
set -eu

FFMPEG_SRC="$(cd "$1" && pwd)"
NDK="${2:-$HOME/Library/Android/sdk/ndk/28.2.13676358}"
API=29 # minSdk
OUT="$(cd "$(dirname "$0")" && pwd)/ffmpeg-android"
HOST="$(uname -s | tr '[:upper:]' '[:lower:]')-x86_64" # NDK ships darwin-x86_64 (universal) / linux-x86_64
TC="$NDK/toolchains/llvm/prebuilt/$HOST/bin"
[ -d "$TC" ] || { echo "No NDK toolchain at $TC"; exit 1; }
JOBS="$(sysctl -n hw.ncpu 2>/dev/null || nproc)"

# alac / ape / wma*: formats the system decoders lack (playback and analysis).
# mp3 / flac / vorbis / opus: for offline track analysis only (playback keeps the platform
# decoders, which come first): the platform MediaCodec path cost ~1.5 s per 15 s excerpt on
# the emulator, FFmpeg ~0.1 s. No AAC: its patent licence comes with the car's own decoder,
# not with ours.
DECODERS="alac ape wmav1 wmav2 wmapro wmalossless mp3 flac vorbis opus"
COMMON="--target-os=android --enable-shared --disable-static --disable-doc --disable-programs
  --disable-everything --disable-avdevice --disable-avformat --disable-swscale --disable-postproc
  --disable-avfilter --disable-network --disable-symver --enable-swresample --disable-v4l2-m2m
  --disable-vulkan --disable-debug --enable-pic
  --nm=$TC/llvm-nm --ar=$TC/llvm-ar --ranlib=$TC/llvm-ranlib --strip=$TC/llvm-strip"
for d in $DECODERS; do COMMON="$COMMON --enable-decoder=$d"; done
# 16 KB pages (Android 15+ devices; Play requires it for native code)
LDFLAGS="-Wl,-z,max-page-size=16384"

build() { # abi arch cpu triple extra-configure...
  local abi=$1 arch=$2 cpu=$3 triple=$4; shift 4
  local prefix="$OUT/build/$abi"
  cd "$FFMPEG_SRC"
  make distclean >/dev/null 2>&1 || true
  ./configure --prefix="$prefix" --arch="$arch" --cpu="$cpu" \
    --cc="$TC/${triple}${API}-clang" --cxx="$TC/${triple}${API}-clang++" \
    --cross-prefix="$TC/llvm-" --extra-ldflags="$LDFLAGS" "$@" $COMMON
  make -j"$JOBS"
  make install
  mkdir -p "$OUT/$abi"
  for lib in avutil swresample avcodec; do
    "$TC/llvm-strip" --strip-unneeded -o "$OUT/$abi/lib$lib.so" "$prefix/lib/lib$lib.so"
  done
}

build arm64-v8a aarch64 armv8-a aarch64-linux-android
build armeabi-v7a arm armv7-a armv7a-linux-androideabi --extra-cflags="-march=armv7-a -mfloat-abi=softfp"
build x86_64 x86_64 x86-64 x86_64-linux-android --disable-asm
build x86 x86 i686 i686-linux-android --disable-asm

rm -rf "$OUT/include"
cp -R "$OUT/build/arm64-v8a/include" "$OUT/include"
rm -rf "$OUT/build"
cd "$FFMPEG_SRC" && make distclean >/dev/null 2>&1 || true
echo "Done: $OUT"
