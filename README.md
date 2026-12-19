# TaoPlayer

An open-source music player for Android Automotive OS (AAOS) head units, with a shared core in
Kotlin Multiplatform.

- Plays from built-in demo tracks, the head unit's local storage and USB drives (FAT32, read
  directly through libaums).
- Decodes ALAC, APE and WMA with a bundled FFmpeg on top of the system decoders
  ([supported formats](docs/SUPPORTED_FORMATS.md)).
- Works with the car's media center, the Car App Library templates while driving, and voice search.
- Restores the last source and position at startup without starting playback on its own.
- A full-screen visualizer stage (OpenGL ES 3.0, Compose Multiplatform UI) while parked.

The shared logic (`shared:*`) builds for the JVM and iOS. See [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md)
for the modules and the extension points.

## Platforms

| Platform | Status |
|---|---|
| Android Automotive OS (Android 10 / API 29 and newer) | Supported |
| Android Auto (phone projection) | In progress: the phone app `apps:mobile`; browse, playback, voice and steering wheel keys work on the DHU ([notes](docs/ANDROID_AUTO.md)) |
| iOS and Apple CarPlay | Planned; the shared modules already compile for iOS |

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
[GitHub releases](https://github.com/GuanTao/TaoPlayer-OSS/releases).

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
