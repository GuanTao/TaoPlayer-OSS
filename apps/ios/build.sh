#!/bin/sh
# Copyright 2026 Yantao Digital Intelligence Inc
# SPDX-License-Identifier: Apache-2.0
#
# Builds and tests the iOS app on a Mac (docs/IOS.md, section 8).
#
#   apps/ios/build.sh test      Kotlin common tests on the iOS simulator
#   apps/ios/build.sh build     generate the Xcode project and build the app for the simulator
#   apps/ios/build.sh run       build, install and launch it on a booted simulator
#   apps/ios/build.sh all       test, then run
#
# SIMULATOR picks the device (default "iPhone 16"). Needs Xcode, a JDK 17+ and XcodeGen.
set -eu

ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
IOS="$ROOT/apps/ios"
SIMULATOR="${SIMULATOR:-iPhone 16}"
BUNDLE_ID="com.yantaodi.taoplayer.oss"
DERIVED="$IOS/build/DerivedData"

need() {
    command -v "$1" >/dev/null 2>&1 || { echo "Missing $1: $2" >&2; exit 1; }
}

kotlin_tests() {
    (cd "$ROOT" && ./gradlew --console=plain iosSimulatorArm64Test)
}

build_app() {
    need xcodegen "install it with 'brew install xcodegen'"
    need xcodebuild "install Xcode"
    (cd "$IOS" && xcodegen generate)
    xcodebuild -project "$IOS/TaoPlayer.xcodeproj" -scheme TaoPlayer -configuration Debug \
        -destination "platform=iOS Simulator,name=$SIMULATOR" -derivedDataPath "$DERIVED" build
}

run_app() {
    build_app
    xcrun simctl boot "$SIMULATOR" 2>/dev/null || true
    open -a Simulator
    xcrun simctl install booted "$DERIVED/Build/Products/Debug-iphonesimulator/TaoPlayer.app"
    xcrun simctl launch booted "$BUNDLE_ID"
    echo "Documents folder for test music:"
    echo "  $(xcrun simctl get_app_container booted "$BUNDLE_ID" data)/Documents"
}

case "${1:-all}" in
    test) kotlin_tests ;;
    build) build_app ;;
    run) run_app ;;
    all) kotlin_tests; run_app ;;
    *) echo "usage: $0 [test|build|run|all]" >&2; exit 2 ;;
esac
