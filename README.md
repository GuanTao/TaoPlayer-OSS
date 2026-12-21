# TaoPlayer

**One codebase. Three platforms. Built for the car.**

TaoPlayer is an open-source music player that runs on Android Automotive OS (AAOS) head units, on
Android phones with Android Auto, and on iPhone, all from one shared Kotlin Multiplatform core.
The playback rules, the music library, the car browse tree and the audio analysis are written once
and run on all three, and the AAOS head unit and the iPhone share the same player stage. On AAOS
and on the Android phone it plays to an audio-reactive aurora visualizer.

Very few open-source players cover the car head unit, the phone in the car and the iPhone with
one shared code base. TaoPlayer is one of them, and it is open source under the Apache License 2.0
(the bundled FFmpeg under the LGPL).

![The aurora visualizer on an AAOS head unit](docs/images/screenshots/aaos-aurora.png)

| AAOS head unit | Android Auto car screen | Phone app |
| :---: | :---: | :---: |
| ![AAOS player](docs/images/screenshots/aaos-player.png) | ![Android Auto Now playing](docs/images/android-auto/10-phone-app-now-playing.png) | <img src="docs/images/android-auto/14-phone-aurora.png" alt="Phone app aurora" width="220"> |

- Plays from built-in demo tracks, the device's local storage and USB drives (FAT32, read
  directly through libaums).
- Decodes ALAC, APE and WMA with a bundled FFmpeg on top of the system decoders
  ([supported formats](docs/SUPPORTED_FORMATS.md)).
- Works with the car's media center, the Car App Library templates while driving, the steering
  wheel keys and voice search.
- Restores the last source and position at startup without starting playback on its own.
- A full-screen visualizer stage (OpenGL ES 3.0, Compose Multiplatform UI) while parked on AAOS,
  and the same aurora on the phone app's screen.

## One core, every screen in the car

| Written once, in `shared:*` and `feature:visualizer` | AAOS | Android phone + Android Auto | iOS |
|---|:---:|:---:|:---:|
| Playback rules: queue, shuffle and repeat, resume points, no autoplay at startup, bad-file skips | ✓ | ✓ | ✓ |
| Library, track cache and storage state machine | ✓ | ✓ | ✓ |
| Car browse tree: folders, all tracks, genres | ✓ | ✓ | ✓ (CarPlay) |
| Real-time spectrum, beat and BPM analysis | ✓ | ✓ | ✓ |
| Player stage: library drawer, playback controls, presets (Compose Multiplatform) | ✓ | | ✓ |
| Aurora visualizer | ✓ | ✓ | Planned (Metal) |

Each platform adds only what its system requires: Media3 and the Car App Library on Android;
AVAudioEngine, the system's Now Playing controls and CarPlay templates on iOS, written in Kotlin
against Apple's frameworks with a Swift shell of under 100 lines. The Linux CI compiles every
line of that Kotlin for iOS on every pull request. See [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md)
for the modules and the extension points, and [docs/IOS.md](docs/IOS.md) for the iOS design.

## Platforms

| Platform | Status |
|---|---|
| Android Automotive OS (Android 10 / API 29 and newer) | Supported (`apps:reference`) |
| Android Auto, with the phone app | Supported (`apps:mobile`, Android 10 / API 29 and newer; [notes](docs/ANDROID_AUTO.md)) |
| iOS 16 and newer, with CarPlay | Preview (`apps/ios`): builds on a Mac and runs in the iOS simulator; [status and roadmap](docs/IOS.md) |

The iOS preview plays the music you copy into TaoPlayer's folder in the Files app (MP3, AAC, ALAC,
FLAC, WAV and more, decoded by iOS), with lock screen and Control Center controls and the shared
player stage. Not there yet: builds for real iPhones and the App Store, CarPlay on a real car
(it needs Apple's CarPlay audio permission; it can be tried in the simulator), the aurora on iOS
(a Metal renderer is planned), and APE / WMA, which need FFmpeg.

### Why there is no aurora on the Android Auto car screen

Under Android Auto, TaoPlayer runs on the phone and the car screen shows only what Android Auto
draws. Media apps may use only Google's templates (lists, buttons, cover art, title and artist);
drawing custom graphics on the car screen is open only to navigation apps. So in an Android Auto
car you get TaoPlayer's browse and Now playing screens, the steering wheel keys and voice, and
the aurora plays on the phone's own screen. On Android Automotive OS, TaoPlayer runs on the head
unit's own system as a normal app, so the aurora fills the car screen while parked.

## Building

Requirements: JDK 17 or newer (Gradle downloads the JDK 11 toolchain the modules compile with),
the Android SDK with platform 37, and NDK 28.2.13676358.

```sh
./gradlew :apps:reference:assembleDebug          # the reference app (AAOS)
./gradlew :apps:mobile:assembleDebug             # the phone app (Android Auto)
./gradlew testDebugUnitTest jvmTest testAndroidHostTest
./gradlew compileKotlinIosArm64                  # iOS klibs; linking a framework needs a Mac
```

Install `apps/reference/build/outputs/apk/debug/reference-debug.apk` on an AAOS emulator or head
unit. The app id is `com.yantaodi.taoplayer.oss`. The phone app,
`apps/mobile/build/outputs/apk/debug/mobile-debug.apk` (`com.yantaodi.taoplayer.oss.mobile`), runs
on a phone and in Android Auto. Signed release APKs are attached to the
[GitHub releases](https://github.com/GuanTao/TaoPlayer-OSS/releases); 1.0.0 has the AAOS app, the
phone app comes with the next release.

The iOS app needs a Mac with Xcode, a JDK 17 or newer and [XcodeGen](https://github.com/yonaskolb/XcodeGen):

```sh
apps/ios/build.sh all                            # Kotlin tests on the simulator, then build and launch the app
```

`apps/ios/build.sh` also takes `test`, `build` or `run`; see [docs/IOS.md](docs/IOS.md#8-building-and-testing).

## Regression

```sh
python tools/regression.py all --serial emulator-5554
```

runs the unit tests, the iOS compile, the release build with lint, the instrumented tests and a
smoke test on an AAOS emulator (API 32 or newer). CI runs the first three on every pull request.

## License

Copyright 2026 Yantao Digital Intelligence Inc.

TaoPlayer is licensed under the [Apache License 2.0](LICENSE). FFmpeg and the code ported from
it in `codec/ffmpeg-android` are licensed under the
[LGPL 2.1 or later](codec/ffmpeg-android/LICENSE). See [NOTICE](NOTICE).

## Contributing

See [CONTRIBUTING.md](CONTRIBUTING.md). Contributions are accepted under the
[Contributor License Agreement](CLA.md). Everyone taking part follows the
[code of conduct](CODE_OF_CONDUCT.md).

Security problems: please report them privately as described in [SECURITY.md](SECURITY.md).
