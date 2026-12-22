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
#   apps/ios/build.sh uitest    XCUITest smoke tests on the simulator
#
# On an iPhone connected by cable (or paired for network use); see docs/IOS.md, section 8.2:
#
#   apps/ios/build.sh device        build, install and launch the app on the iPhone
#   apps/ios/build.sh device-test   XCUITest smoke tests on the iPhone
#   apps/ios/build.sh music DIR     copy the audio files in DIR into the app's folder on the iPhone
#
# SIMULATOR picks the simulator (default: the booted iPhone, else the first available one).
# DEVICE picks the iPhone by name or UDID (default: the first connected one).
# Needs Xcode, a JDK 17+ and XcodeGen; device builds need DEVELOPMENT_TEAM in Config/Local.xcconfig.
set -eu

ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
IOS="$ROOT/apps/ios"
BUNDLE_ID="${TAO_BUNDLE_ID:-com.yantaodi.taoplayer.oss}"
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

# Sets DEVICE_ID, the UDID of the iPhone to use. DEVICE may name it (name or UDID); otherwise the
# first iOS device that devicectl lists.
pick_device() {
    [ -z "${DEVICE_ID:-}" ] || return 0
    json="$(mktemp)"
    xcrun devicectl list devices --json-output "$json" >/dev/null
    DEVICE_ID="$(/usr/bin/python3 - "$json" "${DEVICE:-}" <<'PY'
import json, sys
wanted = sys.argv[2]
for d in json.load(open(sys.argv[1])).get("result", {}).get("devices", []):
    hw = d.get("hardwareProperties", {})
    name = d.get("deviceProperties", {}).get("name", "")
    if hw.get("platform") != "iOS":
        continue
    if wanted and wanted not in (name, hw.get("udid"), d.get("identifier")):
        continue
    print(hw.get("udid", ""))
    break
PY
)"
    rm -f "$json"
    [ -n "$DEVICE_ID" ] || {
        echo "No iPhone found${DEVICE:+ named '$DEVICE'}. Connect it by cable, unlock it and tap Trust." >&2
        exit 1
    }
    echo "iPhone: ${DEVICE:-first connected} ($DEVICE_ID)"
}

need_team() {
    grep -qs '^ *DEVELOPMENT_TEAM *=' "$IOS/Config/Local.xcconfig" || {
        echo "Put 'DEVELOPMENT_TEAM = <team id>' in apps/ios/Config/Local.xcconfig (docs/IOS.md, 8.2)" >&2
        exit 1
    }
}

generate_project() {
    need xcodegen "install it with 'brew install xcodegen'"
    need xcodebuild "install Xcode"
    (cd "$IOS" && xcodegen generate)
}

# xcodebuild on the iPhone; -allowProvisioning* let automatic signing create the profile and
# register the device from the command line (the Apple account must be added in Xcode once).
xcodebuild_device() {
    xcodebuild -project "$IOS/TaoPlayer.xcodeproj" -scheme TaoPlayer -configuration Debug \
        -destination "platform=iOS,id=$DEVICE_ID" -derivedDataPath "$DERIVED" \
        -allowProvisioningUpdates -allowProvisioningDeviceRegistration "$@"
}

run_device() {
    need_team
    pick_device
    generate_project
    xcodebuild_device build
    xcrun devicectl device install app --device "$DEVICE_ID" "$DERIVED/Build/Products/Debug-iphoneos/TaoPlayer.app"
    xcrun devicectl device process launch --device "$DEVICE_ID" "$BUNDLE_ID"
}

device_tests() {
    need_team
    pick_device
    generate_project
    xcodebuild_device test
}

copy_music() {
    dir="${1:?usage: $0 music DIR}"
    pick_device
    for f in "$dir"/*; do
        [ -f "$f" ] || continue
        xcrun devicectl device copy to --device "$DEVICE_ID" --domain-type appDataContainer \
            --domain-identifier "$BUNDLE_ID" --source "$f" --destination "Documents/$(basename "$f")"
    done
    echo "Copied. Tap rescan in the app's library drawer."
}

simulator_ui_tests() {
    pick_simulator
    generate_project
    xcodebuild -project "$IOS/TaoPlayer.xcodeproj" -scheme TaoPlayer -configuration Debug \
        -destination "platform=iOS Simulator,id=$UDID" -derivedDataPath "$DERIVED" test
}

kotlin_tests() {
    (cd "$ROOT" && ./gradlew --console=plain iosSimulatorArm64Test)
}

build_app() {
    pick_simulator
    generate_project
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
    uitest) simulator_ui_tests ;;
    device) run_device ;;
    device-test) device_tests ;;
    music) copy_music "${2:-}" ;;
    *) echo "usage: $0 [test|build|run|all|uitest|device|device-test|music DIR]" >&2; exit 2 ;;
esac
