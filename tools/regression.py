#!/usr/bin/env python3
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
"""
TaoPlayer OSS regression runner: run it before every change (see CONTRIBUTING.md).

Layers:
  jvm     L1  all JVM unit tests, summarized from the JUnit XML reports; iOS targets compile
  build   L2  R8 release builds of the reference and phone apps, lint, 16 KB zipalign check
              (reference APK), signed with the debug key
  device  L3  instrumented tests (MediaControllerQaTest, database upgrade, FFmpeg codecs)
              plus a scripted smoke test of the release APK on an AAOS emulator:
              media center connect (MA-1: no autoplay), visualizer launch, voice search play,
              driving handoff to the Car App and back on park, pause, no crash / ANR in logcat

Usage:
  python tools/regression.py jvm build
  python tools/regression.py device --serial emulator-5554
  python tools/regression.py all --serial emulator-5554

Writes a summary to build/regression/<timestamp>.txt and exits non-zero on any failure.
"""
import argparse
import datetime
import glob
import os
import re
import subprocess
import sys
import time
import xml.etree.ElementTree as ET

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
# The reference app (apps/reference)
PKG = "com.yantaodi.taoplayer.oss"
LAUNCHER = "com.yantaodi.taoplayer.reference.VisualizerActivity"
OUT_DIR = os.path.join(ROOT, "build", "regression")
IS_WIN = os.name == "nt"
GRADLEW = os.path.join(ROOT, "gradlew.bat" if IS_WIN else "gradlew")

JVM_TASKS = [
    "testDebugUnitTest",
    # Kotlin Multiplatform modules: commonTest + jvmTest run on the JVM target
    "jvmTest",
    # KMP modules with an Android target: commonTest + androidHostTest on the JVM
    "testAndroidHostTest",
]
# iOS klibs (main and test) of every KMP module. Cross-compiled on Windows / Linux; linking a
# framework and running the iOS tests needs a Mac.
IOS_COMPILE_TASKS = [
    "compileKotlinIosArm64",
    "compileKotlinIosSimulatorArm64",
    "compileTestKotlinIosSimulatorArm64",
]
CONNECTED_TASKS = [
    ":apps:reference:connectedDebugAndroidTest",
    ":platform:android-storage:connectedDebugAndroidTest",
    ":codec:ffmpeg-android:connectedDebugAndroidTest",
    ":platform:android-media:connectedDebugAndroidTest",
]

results = []  # (name, ok, detail)


def log(msg):
    print(msg, flush=True)


def record(name, ok, detail=""):
    results.append((name, ok, detail))
    log(("PASS " if ok else "FAIL ") + name + (f"  ({detail})" if detail else ""))


def run(cmd, env=None, timeout=3600, check=False):
    proc = subprocess.run(cmd, cwd=ROOT, env=env, capture_output=True, text=True,
                          encoding="utf-8", errors="replace", timeout=timeout)
    if check and proc.returncode != 0:
        log(proc.stdout[-4000:])
        log(proc.stderr[-4000:])
    return proc


def gradle(*tasks, env=None):
    cmd = [GRADLEW, "--console=plain", *tasks]
    log("$ gradlew " + " ".join(tasks))
    return run(cmd, env=env, check=True)


def sdk_dir():
    for key in ("ANDROID_HOME", "ANDROID_SDK_ROOT"):
        if os.environ.get(key):
            return os.environ[key]
    with open(os.path.join(ROOT, "local.properties"), encoding="utf-8") as f:
        for line in f:
            if line.startswith("sdk.dir="):
                return line.split("=", 1)[1].strip().replace("\\:", ":").replace("\\\\", "\\")
    raise SystemExit("Android SDK not found")


def build_tool(name):
    tools = sorted(glob.glob(os.path.join(sdk_dir(), "build-tools", "*")))
    exe = name + (".bat" if IS_WIN and name == "apksigner" else ".exe" if IS_WIN else "")
    return os.path.join(tools[-1], exe)


def test_report_summary(pattern):
    total = failed = skipped = 0
    for path in glob.glob(os.path.join(ROOT, pattern), recursive=True):
        try:
            suite = ET.parse(path).getroot()
        except ET.ParseError:
            continue
        suites = [suite] if suite.tag == "testsuite" else suite.findall("testsuite")
        for s in suites:
            total += int(s.get("tests", 0))
            failed += int(s.get("failures", 0)) + int(s.get("errors", 0))
            skipped += int(s.get("skipped", 0))
    return total, failed, skipped


# ---------------------------------------------------------------- L1

def layer_jvm():
    proc = gradle(*JVM_TASKS)
    total, failed, skipped = test_report_summary("**/build/test-results/**/TEST-*.xml")
    ok = proc.returncode == 0 and failed == 0 and total > 0
    record("L1 JVM unit tests", ok, f"{total} tests, {failed} failed, {skipped} skipped")
    proc = gradle(*IOS_COMPILE_TASKS)
    record("L1 iOS targets compile (KMP modules)", proc.returncode == 0)


# ---------------------------------------------------------------- L2

def release_apk_path():
    return os.path.join(OUT_DIR, "ref.apk")


def sign_apk(unsigned, out):
    ks = os.path.join(os.path.expanduser("~"), ".android", "debug.keystore")
    return run([build_tool("apksigner"), "sign", "--ks", ks, "--ks-pass", "pass:android",
                "--key-pass", "pass:android", "--out", out, unsigned])


def layer_build():
    proc = gradle(":apps:reference:assembleRelease", ":apps:reference:lintDebug",
                  ":apps:mobile:assembleRelease", ":apps:mobile:lintDebug")
    record("L2 release build + lint", proc.returncode == 0)
    if proc.returncode != 0:
        return
    unsigned = glob.glob(os.path.join(ROOT, "apps/reference/build/outputs/apk/release/*.apk"))
    if not unsigned:
        record("L2 release APK present", False)
        return
    apk = unsigned[0]
    za = run([build_tool("zipalign"), "-c", "-P", "16", "4", apk])
    record("L2 zipalign 16 KB", za.returncode == 0)
    os.makedirs(OUT_DIR, exist_ok=True)
    sign = sign_apk(apk, release_apk_path())
    record("L2 sign release APK with debug key", sign.returncode == 0,
           "" if sign.returncode == 0 else sign.stderr.strip()[-300:])


# ---------------------------------------------------------------- L3

class Device:
    def __init__(self, serial):
        self.serial = serial
        self.adb_path = os.path.join(sdk_dir(), "platform-tools", "adb.exe" if IS_WIN else "adb")

    def adb(self, *args, timeout=600):
        return run([self.adb_path, "-s", self.serial, *args], timeout=timeout)

    def sh(self, cmd, timeout=120):
        return self.adb("shell", cmd, timeout=timeout).stdout

    def user(self):
        return self.sh("am get-current-user").strip() or "0"

    def resumed_activity(self):
        out = self.sh("dumpsys activity activities")
        m = re.findall(r"(?:topResumedActivity|mResumedActivity|ResumedActivity)[:=].*?\{[^}]*?\s(\S+/\S+)", out)
        return m[0] if m else ""

    def session_state(self, pkg=PKG):
        # Our own session block: "package=<PKG>" followed by its "state=PlaybackState {state=...}"
        # (the "Media button session is <PKG>/..." line above the stack must not be used: the
        # block after it belongs to another session). API 32 prints state=2, API 33+ PAUSED(2).
        out = self.sh("dumpsys media_session")
        found = re.search(r"package=" + re.escape(pkg) + r"\s", out)
        if not found:
            return None
        idx = found.start()
        m = re.search(r"state=PlaybackState \{state=([A-Z_]+\(\d+\)|\d+)", out[idx:idx + 2000])
        if not m:
            return "?"
        s = m.group(1)
        return {"0": "NONE", "1": "STOPPED", "2": "PAUSED", "3": "PLAYING", "6": "BUFFERING",
                "7": "ERROR"}.get(s, s.split("(")[0])

    def wait_for(self, predicate, seconds):
        end = time.time() + seconds
        while time.time() < end:
            value = predicate()
            if value:
                return value
            time.sleep(1)
        return predicate()


GUEST_LOAD_LIMIT = 8.0


def guest_load(dev):
    try:
        return float(dev.sh("cat /proc/loadavg").split()[0])
    except (ValueError, IndexError):
        return 0.0


def layer_device(serial):
    dev = Device(serial)
    if "device" not in dev.adb("get-state").stdout:
        record("L3 device online", False, serial)
        return
    dev.wait_for(lambda: dev.sh("getprop sys.boot_completed").strip() == "1", 300)
    sdk = dev.sh("getprop ro.build.version.sdk").strip()
    product = dev.sh("getprop ro.product.model").strip()
    # A CPU-starved guest (seen after ~8 h of emulator uptime: surfaceflinger spinning, load 20-30)
    # times out media controllers and MediaCodec in ways that look like regressions. Give a busy
    # guest up to 2 minutes to settle and report the load, so such a run is recognisable.
    load = dev.wait_for(lambda: guest_load(dev) < GUEST_LOAD_LIMIT and guest_load(dev), 120) or guest_load(dev)
    note = "" if load < GUEST_LOAD_LIMIT else f" -- WARNING: guest overloaded, results unreliable (reboot the emulator)"
    record("L3 device online", True, f"{serial} {product} API {sdk}, load {load:.1f}{note}")

    env = dict(os.environ, ANDROID_SERIAL=serial)
    # One Gradle run per module: with the configuration cache, tasks of one build run in parallel,
    # and one module's install / uninstall on the shared device can kill another's test process
    # (seen as "Process crashed" in the codec tests once they had samples and ran for minutes).
    returncodes = [gradle(task, env=env).returncode for task in CONNECTED_TASKS]
    total, failed, skipped = test_report_summary("**/build/outputs/androidTest-results/connected/**/TEST-*.xml")
    record("L3 instrumented tests", not any(returncodes) and failed == 0,
           f"{total} tests, {failed} failed, {skipped} skipped")

    smoke(dev)


SERVICE = "com.yantaodi.taoplayer.core.playback.TaoMediaLibraryService"


def smoke(dev):
    smoke_app(dev, "L3 smoke", PKG, release_apk_path(), LAUNCHER)
    dev.sh(f"am force-stop --user {dev.user()} {PKG}")


def smoke_app(dev, label, pkg, apk, launcher):
    """Head unit flows on a release build: media center, launcher screen, voice, driving, pause."""
    if not os.path.exists(apk):
        record(f"{label}: release APK", False, "run the build layer first")
        return
    screen = launcher.rsplit(".", 1)[1]
    # The instrumented run leaves the debug build installed with the same key: replace it
    inst = dev.adb("install", "-r", "-d", apk, timeout=600)
    record(f"{label}: install release APK", "Success" in inst.stdout,
           "" if "Success" in inst.stdout else inst.stdout.strip()[-200:])
    user = dev.user()
    state = lambda: dev.session_state(pkg)
    on_screen = lambda: screen in dev.resumed_activity() and dev.resumed_activity()
    dev.sh(f"pm grant --user {user} {pkg} android.permission.READ_MEDIA_AUDIO")
    dev.sh(f"am force-stop --user {user} {pkg}")
    dev.sh("cmd car_service emulate-driving-state park")
    dev.adb("logcat", "-c")
    time.sleep(1)

    # 1. Media center connects (MediaBrowserService start scenario); MA-1: no autoplay
    dev.sh(f"am start --user {user} -a android.car.intent.action.MEDIA_TEMPLATE "
           f"--es android.car.intent.extra.MEDIA_COMPONENT {pkg}/{SERVICE}")
    first = dev.wait_for(state, 20)
    record(f"{label}: media session published", first is not None, f"state={first}")
    time.sleep(3)
    record(f"{label}: MA-1 no autoplay on connect", state() != "PLAYING", f"state={state()}")

    # 2. Launcher screen (launcher intent)
    dev.sh(f"am start --user {user} -a android.intent.action.MAIN -c android.intent.category.LAUNCHER "
           f"-f 0x10200000 -n {pkg}/{launcher}")
    act = dev.wait_for(on_screen, 15)
    record(f"{label}: visualizer resumed", bool(act), dev.resumed_activity())

    # 3. Voice search starts playback (VC-1)
    dev.sh(f"am start --user {user} -a android.media.action.MEDIA_PLAY_FROM_SEARCH "
           f"-e query '' -n {pkg}/{launcher}")
    playing = dev.wait_for(lambda: state() == "PLAYING", 20)
    record(f"{label}: voice search plays", bool(playing), f"state={state()}")

    # 4. Driving: handoff to the distraction-optimized Car App page, playback continues
    dev.sh("cmd car_service emulate-driving-state drive")
    car = dev.wait_for(lambda: dev.resumed_activity().startswith(pkg + "/")
                       and "CarAppActivity" in dev.resumed_activity() and dev.resumed_activity(), 40)
    record(f"{label}: driving hands off to Car App", bool(car), dev.resumed_activity())
    record(f"{label}: playback continues while driving", state() == "PLAYING", f"state={state()}")

    # 5. Park: back to the launcher screen. Stay in drive a few seconds first.
    # (Parking within ~1.5 s of the very first, cold Car App start used to leave the Car App page
    # in front; TaoCarSession now waits for the page to start. Not gated here: it needs a fresh
    # install and tight timing.)
    time.sleep(6)
    dev.sh("cmd car_service emulate-driving-state park")
    back = dev.wait_for(on_screen, 20)
    record(f"{label}: park returns to visualizer", bool(back), dev.resumed_activity())

    # 6. System pause
    dev.sh("cmd media_session dispatch pause")
    paused = dev.wait_for(lambda: state() == "PAUSED", 10)
    record(f"{label}: system pause", bool(paused), f"state={state()}")

    # 7. No crash / ANR of this app's process during its smoke test
    logcat = dev.adb("logcat", "-d", "-b", "crash,main,system").stdout
    own = re.compile(re.escape(pkg) + r"(?![\w.])")
    crash = [l for l in logcat.splitlines() if ("FATAL EXCEPTION" in l or "ANR in" in l) and own.search(l)]
    fatal_ctx = re.findall(r"FATAL EXCEPTION.*\n.*Process: " + re.escape(pkg) + r"(?![\w.])", logcat)
    record(f"{label}: no crash / ANR", not crash and not fatal_ctx, "; ".join(crash)[:300])
    with open(os.path.join(OUT_DIR, f"logcat-{dev.serial}.txt"), "w", encoding="utf-8") as f:
        f.write(logcat)


# ---------------------------------------------------------------- main

def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("layers", nargs="+", choices=["jvm", "build", "device", "smoke", "all"])
    parser.add_argument("--serial", action="append", default=[], help="emulator / device serial (repeatable)")
    args = parser.parse_args()
    layers = {"jvm", "build", "device"} if "all" in args.layers else set(args.layers)
    os.makedirs(OUT_DIR, exist_ok=True)
    started = datetime.datetime.now()

    if "jvm" in layers:
        layer_jvm()
    if "build" in layers:
        layer_build()
    if "device" in layers or "smoke" in layers:
        if not args.serial:
            record("L3 device", False, "no --serial given")
        for serial in args.serial:
            if "device" in layers:
                layer_device(serial)
            else:
                smoke(Device(serial))

    head = run(["git", "rev-parse", "--short", "HEAD"]).stdout.strip()
    dirty = "+dirty" if run(["git", "status", "--porcelain", "--", ".", ":!.idea"]).stdout.strip() else ""
    lines = [f"TaoPlayer OSS regression {started:%Y-%m-%d %H:%M} @ {head}{dirty}"]
    lines += [("PASS " if ok else "FAIL ") + name + (f"  ({detail})" if detail else "")
              for name, ok, detail in results]
    failed = sum(1 for _, ok, _ in results if not ok)
    lines.append(f"{len(results) - failed}/{len(results)} checks passed")
    summary = "\n".join(lines)
    path = os.path.join(OUT_DIR, f"{started:%Y%m%d-%H%M%S}.txt")
    with open(path, "w", encoding="utf-8") as f:
        f.write(summary + "\n")
    log("\n" + summary + f"\n-> {os.path.relpath(path, ROOT)}")
    sys.exit(1 if failed else 0)


if __name__ == "__main__":
    main()
