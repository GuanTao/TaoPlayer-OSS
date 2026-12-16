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

cmake_minimum_required(VERSION 3.22.1)
project(taousbioctl C)

add_library(taousbioctl SHARED tao_usb_ioctl.c)
target_link_libraries(taousbioctl log)
# Google Play requires 16 KB page alignment for native libraries (and 16 KB page-size devices
# cannot load 4 KB aligned ELF segments)
target_link_options(taousbioctl PRIVATE "-Wl,-z,max-page-size=16384")
