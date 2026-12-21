# TaoPlayer

An open-source music player for the car: one Kotlin Multiplatform core for Android Automotive OS
(AAOS) head units and for Android Auto through the phone app, with an iOS app in development. On
AAOS and on the phone it plays to an audio-reactive aurora visualizer.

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

The shared logic (`shared:*`) builds for the JVM and iOS. See [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md)
for the modules and the extension points.

## Platforms

| Platform | Status |
|---|---|
| Android Automotive OS (Android 10 / API 29 and newer) | Supported (`apps:reference`) |
| Android Auto, with the phone app | Supported (`apps:mobile`, Android 10 / API 29 and newer; [notes](docs/ANDROID_AUTO.md)) |
| iOS, with CarPlay | In development (`apps/ios`; [design and status](docs/IOS.md)) |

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
