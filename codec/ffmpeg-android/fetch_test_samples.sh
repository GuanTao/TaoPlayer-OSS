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
# Downloads FFmpeg FATE samples for CodecDecodeTest into codec/ffmpeg-android/build/codec-samples (packaged
# as androidTest assets; not committed). Then: ./gradlew :codec:ffmpeg-android:connectedDebugAndroidTest
set -eu
OUT="$(cd "$(dirname "$0")" && pwd)/build/codec-samples"
mkdir -p "$OUT"
B=https://fate-suite.ffmpeg.org
for f in lossless-audio/inside.m4a lossless-audio/luckynight-partial.ape \
         lossless-audio/luckynight-mac380-c2000.ape lossless-audio/luckynight-mac394b1-c4000.ape \
         lossless-audio/NoLegacy-cut.ape lossless-audio/sine-24bit-mac1326-c5000.ape \
         lossless-audio/luckynight-partial.wma wmapro/Beethovens_9th-1_small.wma; do
  curl -sfL -o "$OUT/$(basename "$f")" "$B/$f"
done
curl -sfL -o "$OUT/large_superframe.wma" https://samples.ffmpeg.org/A-codecs/WMA/large_superframe.wma
ls -l "$OUT"
