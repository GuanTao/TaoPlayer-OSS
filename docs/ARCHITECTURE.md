# TaoPlayer architecture

TaoPlayer is a music player for Android Automotive OS (AAOS) head units. This repository holds its
open-source core: the shared logic (Kotlin Multiplatform), the Android platform layer, the FFmpeg
codec module, the visualizer stage and a reference app that builds all of it into a working player.

## 1. Modules

```
apps/reference            Reference AAOS app (com.yantaodi.taoplayer.oss)
apps/mobile               Phone app for Android Auto (com.yantaodi.taoplayer.oss.mobile)
apps/ios                  iOS app shell (Swift, XcodeGen) and apps/ios-shared, the TaoShared framework
feature/visualizer        Visualizer stage: KMP + Compose Multiplatform, OpenGL ES renderer on Android
platform/android-media    Media3 playback runtime, MediaLibraryService, cover art provider
platform/android-storage  USB drives (libaums), local media store, database driver
platform/android-car      Car App Library templates
codec/ffmpeg-android      FFmpeg decoders (ALAC / APE / WMA) and the APE / ASF extractors
platform/ios-media        iOS: AVAudioEngine engine, audio session, Now Playing, Documents source
shared/foundation         Logging, clocks, hashing, dispatchers
shared/model              Tracks, play contexts, visual and audio models
shared/database           Track cache and resume points on androidx.sqlite
shared/settings           User preferences on DataStore
shared/library            LibraryRepository, storage state machine, browse tree
shared/playback           PlaybackController and the playback rules
shared/audio-signal       Real-time spectrum, beat and BPM analysis
build-logic               Gradle convention plugins
```

`shared:*` modules are Kotlin Multiplatform (JVM, iosArm64, iosSimulatorArm64) and use no Android
API. `feature:visualizer` is KMP with an Android target; its stage UI lives in `commonMain`, and the
platform parts (the GL canvas, the license overlay) are `expect` / `actual` in `StagePlatform.kt`.
`platform:android-*` and `codec:*` are Android only; `platform:ios-media` and `apps:ios-shared` are
Kotlin for iOS only (see [IOS.md](IOS.md)).

Dependencies point one way: `apps` -> `feature` / `platform` -> `shared`. Nothing in `shared`
depends on a platform module.

## 2. Runtime

The player is service first. `TaoMediaLibraryService` (Media3 `MediaLibraryService`) owns the
`TaoPlaybackRuntime`, which is created once per process. Activities, the media center, the Car App
and voice assistants are all clients of the same session.

`PlaybackController` (shared) holds the playback rules: library and queue bookkeeping, play
contexts, the play held back during the startup restore (no autoplay on connect), bad-file and
USB-loss handling and resume points. On Android it drives Media3 ExoPlayer through the
`PlaybackEngine` interface.

`LibraryRepository` (shared) switches between sources (built-in demo tracks, local storage, USB
drives), restores the last source at startup and follows USB permission and detach events through
`StorageStateMachine`.

## 3. Browse tree

The root of the media browse tree has three tabs: folders, all tracks and genres. The tree is built
by pure functions over a `BrowseIndex`, so it is the same on every platform.

## 4. Extension points

The open core runs on its own. Each extension point below is optional and has a no-op default;
an app can register its own implementations to add features on top of the core.

1. **Play contexts.** `PlayContext` is `Library` or `Extension(type, id)`. A
   `PlayContextResolver` registered for a type turns its contexts into tracks. An extension nobody
   resolves has no tracks, and playback falls back to the library.
2. **Sources.** The library reads tracks through the `LocalLibrarySource` and `UsbDriveSource`
   interfaces; each platform supplies its own implementations.
3. **Browse tabs.** A `BrowseSectionProvider` (and, for the Car App, a `CarBrowseExtension`) can add
   root tabs in front of the open ones.
4. **Voice search.** `VoiceQueryResolver` links form a chain. The core matches song titles and
   artists; a resolver can map other words to a play context.
5. **PCM tap.** Several `PcmTap` subscribers can receive the decoded PCM. The visualizer analysis
   is one of them.
6. **Real-time metrics.** `AudioFrameMetrics` carries band energies, a 32-band spectrum, RMS, beat
   pulse, BPM and spectral centroid at about 15 Hz. Anything derived from them is computed by its
   subscriber, not on the render path.
7. **Palette sources.** The stage colors come from a registry of `PaletteSource`s. The core ships
   album art, cabin ambient and spectral warmth; a `StageExtension` can register more.
8. **Stage slots.** `StageExtension` adds optional parts to the stage (library tabs, overlays,
   settings). `StageExtension.NONE` is the open stage.
9. **Databases.** An extension keeps its own tables in its own database file, so the core database
   upgrades independently. A `VolumeScanListener` is told about every track a scan finds.
10. **Plugin.** `PlaybackPlugin` bundles the extension points of the playback runtime
    (`PlaybackExtensions`, `MediaBrowseExtension`, PCM taps). It is installed once, before the
    runtime starts.

## 5. Building and testing

See [README.md](../README.md). `python tools/regression.py all --serial <device>` runs the full
regression: JVM and iOS-compile checks, lint, the reference app build, the instrumented tests and
a smoke test on a device or emulator.
