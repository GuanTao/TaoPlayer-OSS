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

## Building

Requirements: JDK 17 or newer (Gradle downloads the JDK 11 toolchain the modules compile with),
the Android SDK with platform 37, and NDK 28.2.13676358.

```sh
./gradlew :apps:reference:assembleDebug          # the reference app
./gradlew testDebugUnitTest jvmTest testAndroidHostTest
./gradlew compileKotlinIosArm64                  # iOS klibs; linking a framework needs a Mac
```

Install `apps/reference/build/outputs/apk/debug/apps-reference-debug.apk` (or whatever the
output is named) on an AAOS emulator or head unit. The app id is `com.yantaodi.taoplayer.oss`.

## Regression

```sh
python tools/regression.py all --serial emulator-5554
```

runs the unit tests, the iOS compile, the release build with lint, the instrumented tests and a
smoke test on an AAOS emulator (API 32 or newer). CI runs the first three on every pull request.

## License

TaoPlayer is licensed under the [Apache License 2.0](LICENSE). FFmpeg and the code ported from
it in `codec/ffmpeg-android` are licensed under the
[LGPL 2.1 or later](codec/ffmpeg-android/LICENSE). See [NOTICE](NOTICE).

## Contributing

See [CONTRIBUTING.md](CONTRIBUTING.md). Contributions are accepted under the
[Contributor License Agreement](CLA.md).
