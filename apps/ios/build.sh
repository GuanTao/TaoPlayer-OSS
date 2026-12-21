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
# SIMULATOR picks the device (default: the booted iPhone, else the first available one).
# Needs Xcode, a JDK 17+ and XcodeGen.
set -eu

ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
IOS="$ROOT/apps/ios"
BUNDLE_ID="com.yantaodi.taoplayer.oss"
DERIVED="$IOS/build/DerivedData"

need() {
    command -v "$1" >/dev/null 2>&1 || { echo "Missing $1: $2" >&2; exit 1; }
}

# xcode-select may point at the Command Line Tools; use Xcode.app when it is there.
if [ -z "${DEVELOPER_DIR:-}" ] && ! xcodebuild -version >/dev/null 2>&1 && [ -d /Applications/Xcode.app ]; then
    export DEVELOPER_DIR=/Applications/Xcode.app/Contents/Developer
fi

# Sets SIMULATOR (a name) and UDID. SIMULATOR may be given; otherwise the booted iPhone,
# else the first available iPhone. A UDID is used from here on, since "booted" is ambiguous
# when more than one simulator is running.
pick_simulator() {
    [ -z "${UDID:-}" ] || return 0
    list="$(xcrun simctl list devices available | grep -E '^ +iPhone|^ +iPad')"
    if [ -n "${SIMULATOR:-}" ]; then
        line="$(printf '%s\n' "$list" | grep -F "    $SIMULATOR (" | head -1)"
    else
        line="$(printf '%s\n' "$list" | grep -E '^ +iPhone.*\(Booted\)' | head -1)"
        [ -n "$line" ] || line="$(printf '%s\n' "$list" | grep -E '^ +iPhone' | head -1)"
    fi
    [ -n "$line" ] || { echo "No simulator named '${SIMULATOR:-iPhone}'; add one in Xcode" >&2; exit 1; }
    UDID="$(printf '%s\n' "$line" | sed -E 's/.*\(([0-9A-F-]{36})\).*/\1/')"
    SIMULATOR="$(printf '%s\n' "$line" | sed -E 's/^ +//; s/ \([0-9A-F-]{36}\).*//')"
    echo "Simulator: $SIMULATOR ($UDID)"
}

kotlin_tests() {
    (cd "$ROOT" && ./gradlew --console=plain iosSimulatorArm64Test)
}

build_app() {
    need xcodegen "install it with 'brew install xcodegen'"
    need xcodebuild "install Xcode"
    pick_simulator
    (cd "$IOS" && xcodegen generate)
    xcodebuild -project "$IOS/TaoPlayer.xcodeproj" -scheme TaoPlayer -configuration Debug \
        -destination "platform=iOS Simulator,id=$UDID" -derivedDataPath "$DERIVED" build
}

run_app() {
    build_app
    xcrun simctl boot "$UDID" 2>/dev/null || true
    xcrun simctl bootstatus "$UDID" >/dev/null 2>&1 || true
    # The simulator window: Simulator.app, or DeviceHub.app from Xcode 27 on. Optional.
    open -a Simulator 2>/dev/null || open -a DeviceHub 2>/dev/null \
        || open "${DEVELOPER_DIR:-$(xcode-select -p)}/../Applications/DeviceHub.app" 2>/dev/null || true
    xcrun simctl install "$UDID" "$DERIVED/Build/Products/Debug-iphonesimulator/TaoPlayer.app"
    xcrun simctl launch "$UDID" "$BUNDLE_ID"
    echo "Documents folder for test music:"
    echo "  $(xcrun simctl get_app_container "$UDID" "$BUNDLE_ID" data)/Documents"
}

case "${1:-all}" in
    test) kotlin_tests ;;
    build) build_app ;;
    run) run_app ;;
    all) kotlin_tests; run_app ;;
    *) echo "usage: $0 [test|build|run|all]" >&2; exit 2 ;;
esac
