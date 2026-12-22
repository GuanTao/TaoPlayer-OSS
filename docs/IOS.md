# TaoPlayer for iOS: technical design

Status: preview (milestone I1). The app builds on a Mac and runs in the iOS simulator; it has not
been run on an iPhone yet. See [Building and testing](#8-building-and-testing).

Distribution: this open-source edition is published as source code on GitHub only. It is not
distributed through the App Store or TestFlight; anyone can build it and run it on their own iPhone
(section 8.2).

## 1. Goal and scope

TaoPlayer on iPhone, with CarPlay as the car counterpart of Android Auto. The first version plays
the music the user puts on the phone, shows the same stage (library drawer, playback HUD, presets)
as the Android apps, and offers a CarPlay browse tree and Now Playing screen.

In scope for the first release (I1 to I3):

- Local files: the app's Documents folder (filled from the Files app or Finder) and, from I2, folders
  the user picks in the Files app (iCloud Drive, a USB drive on the iPhone's port, another app's
  folder).
- Formats AVFoundation decodes: MP3, AAC / M4A, ALAC, FLAC, WAV, AIFF, CAF (Opus in CAF).
- Background audio, lock screen and Control Center controls, headphone / car buttons, interruptions.
- The shared stage UI (Compose Multiplatform) with a static backdrop, then the aurora on Metal (I3).
- CarPlay: folders / all tracks / genres tabs and the system Now Playing screen.

Out of scope: App Store and TestFlight distribution (the open-source edition ships as source on
GitHub), APE and WMA (no FFmpeg on iOS, see section 6), and for the first release the Apple Music
library (DRM tracks cannot be decoded by the app), streaming, iPad layouts and a watch app.

## 2. Approach: Kotlin Multiplatform core, thin Swift shell

The repository is already built for this. Every `shared:*` module compiles for `iosArm64` and
`iosSimulatorArm64` (CI checks it on every pull request), and the stage UI of `feature:visualizer`
lives in `commonMain` with `expect` / `actual` platform parts that already have an iOS version.

Options considered:

| | Native Swift app | KMP core + SwiftUI screens | **KMP core + shared Compose UI + thin Swift shell** |
|---|---|---|---|
| Playback rules, library, browse tree | Rewritten in Swift | Shared | Shared |
| Phone UI | Rewritten in SwiftUI | Rewritten in SwiftUI | **Shared stage (`VisualizerStageScreen`)** |
| Checked without a Mac | Nothing | Kotlin parts | **Everything but ~80 lines of Swift** |
| Native look | Best | Best | Same look as the Android apps |

The third option is chosen. It keeps one implementation of the playback rules (startup hold,
bad-file skips, resume points), one stage UI, and it puts nearly all iOS code in Kotlin, where the
existing Linux CI compiles it (`compileKotlinIosArm64`). That matters because there is no macOS CI:
only the Swift shell and the final link need a Mac.

The platform code is Kotlin against Apple's frameworks through Kotlin/Native's bundled bindings
(`platform.AVFAudio`, `platform.MediaPlayer`, `platform.CarPlay`, ...). Swift is used only where
Xcode needs a Swift or Objective-C class by name: the app delegate and the two scene delegates.

## 3. Modules

```
apps/ios                  Xcode project (XcodeGen spec), Swift shell: AppDelegate, SceneDelegate,
                          CarPlaySceneDelegate, Info.plist keys, entitlements
apps/ios-shared           The TaoShared framework the app links: the stage host
                          (ComposeUIViewController), the CarPlay templates, the Swift entry points
platform/ios-media        iOS platform layer (Kotlin, iOS targets only): AVAudioEngine queue
                          engine, audio session, Now Playing and remote commands, the Documents
                          library source, the runtime that wires them to the shared modules
shared/*, feature/visualizer   Unchanged, plus two small additions (below)
```

Dependencies point the same way as on Android: `apps/ios` -> `apps:ios-shared` ->
`platform:ios-media` / `feature:visualizer` -> `shared:*`.

Additions to the shared modules in I1:

- `shared:playback` `PlayOrder`: the play order of a queue (shuffle, repeat, next / previous,
  first / last). ExoPlayer does this on Android; on iOS the engine is a plain `AVAudioPlayerNode`, so
  the rules are written once in common code and unit tested on the JVM in CI.
- `shared:audio-signal` `offerPcmFloat` (iosMain): feeds the analysis from `AVAudioPCMBuffer`'s
  float channels, the counterpart of the Android `ByteBuffer` overload.

## 4. Playback

### 4.1 Engine

`AvAudioEngineQueue` implements the shared `QueueEngine` interface (the same contract as
`ExoPlayerEngine`), so `PlaybackController` runs unchanged:

- `AVAudioEngine` with one `AVAudioPlayerNode` into the main mixer. Each item is opened as an
  `AVAudioFile` and played with `scheduleSegment` from the start frame; a seek stops the node and
  schedules the segment again from the new frame.
- A generation counter discards completion callbacks of segments that were stopped (seek, skip,
  new playlist), so only a segment that really played to the end advances the queue.
- The end of an item follows `PlayOrder`: repeat one plays it again, repeat all wraps, repeat off
  ends. Next / previous treat repeat one as off, like Media3.
- A file that cannot be opened reports `PlaybackEngine.Error` (the `NSError` code and domain); the
  controller's existing rules skip it and count it as a bad file.
- Position comes from the node's render time plus the segment's start frame.
- Callbacks from the render thread are moved to the main thread before they reach the controller.

Why `AVAudioEngine` and not `AVQueuePlayer`: the visualizer needs the decoded PCM. A tap on the
main mixer (`installTapOnBus`) gives it in a few lines, where `AVPlayer` would need an
`MTAudioProcessingTap` per item. The engine also plays PCM buffers the app makes itself (the demo
synthesizer, milestone I2). The cost is that queueing, gapless handover and seeking are ours;
gapless (scheduling the next file before the current one ends) is milestone I3.

### 4.2 System integration

- `AVAudioSession` category `.playback`, `UIBackgroundModes = audio`, so playback continues with
  the screen locked and in CarPlay.
- Interruptions (calls, Siri, alarms) pause, and resume when the system says so. A route change
  that loses the old output (headphones unplugged, CarPlay disconnected) pauses, as iOS users
  expect. An engine configuration change restarts the engine at the current position.
- `MPNowPlayingInfoCenter` gets title, artist, album, duration, position and rate from the
  controller's `PlaybackSnapshot`; `MPRemoteCommandCenter` maps play, pause, toggle, next, previous
  and scrubbing to the controller. This also drives the lock screen, Control Center, AirPods and
  the CarPlay Now Playing screen.

## 5. Library sources

iOS has no USB host API for apps, and no MediaStore equivalent for files. The shared
`LibraryRepository` is used as is, with:

- `DocumentsLibrarySource` (`LocalLibrarySource`): scans the app's Documents folder recursively.
  `UIFileSharingEnabled` and `LSSupportsOpeningDocumentsInPlace` make that folder visible in the
  Files app and in Finder, so the user can copy music in. No permission prompt is needed.
- `NoUsbDriveSource` (`UsbDriveSource`): reports no drives and that it cannot ask for access, so the
  USB branch of the state machine never starts.
- Track ids are derived from the path relative to Documents, and the track URI is
  `tao-docs://<relative path>`, resolved against the current Documents folder at play time: the
  container path changes when the app is updated or reinstalled, and absolute paths in the track
  cache and resume points would break.
- The track cache and resume points use the same `TaoMediaDatabase` with the bundled SQLite driver
  (the shared module's comment already plans this), in Application Support.

I2 adds folders picked in the Files app through `UIDocumentPickerViewController`, kept as
security-scoped bookmarks. That is also how a USB drive on the iPhone's port is reached: the
system mounts it and the user picks a folder on it. Tags and artwork (`AVAsset` metadata) and the
built-in demo tracks also come in I2 (the procedural demo synthesizer moves from
`platform:android-media` into a shared module so both platforms use one copy). Until then titles
come from file names and an empty Documents folder shows an empty library.

## 6. Codecs and licensing

FLAC and ALAC are decoded by iOS itself. APE and WMA are the only formats on the Android list that
iOS cannot decode, and they would need FFmpeg.

Decision: **the iOS app does not include FFmpeg.** APE and WMA files are listed and then skipped
with the usual "skipped a track that could not be decoded" notice. This keeps the iOS app free of
LGPL code and of the question of how the LGPL's relinking terms apply to an iOS binary. Users with
APE or WMA files can convert them to FLAC or ALAC without loss. The Android apps keep their FFmpeg
module (`codec/ffmpeg-android`).

The rest of the iOS code is Apache 2.0 with the usual header. Its libraries (Compose
Multiplatform, kotlinx, androidx.sqlite) are Apache 2.0, and the SQLite that the bundled driver
compiles in is public domain; the iOS license screen (I2) lists them like the Android one.

## 7. CarPlay

Apple's CarPlay audio apps, like Android Auto media apps, may only use system templates. So, as on
Android Auto, the aurora stays on the phone and the car screen shows:

- A `CPTabBarTemplate` with the open browse tabs (`BrowseSections.OPEN`: folders, all tracks,
  genres), filled from the shared `BrowseIndex` and `libraryBrowseChildren`, the same grouping and
  order as the Android media service and Car App.
- A tap on a track plays it in the library context and shows `CPNowPlayingTemplate`, which reads
  `MPNowPlayingInfoCenter` and sends `MPRemoteCommandCenter` commands, so it needs no code of its own.
- Lists are cut to `CPListTemplate.maximumItemCount`, the host's limit.

CarPlay needs the `com.apple.developer.carplay-audio` entitlement, which Apple grants on request
to the developer account. The project uses it for simulator builds only (Xcode's CarPlay window
under I/O > External Displays). Device builds leave it out until Apple has granted it; then the
provisioning profile and the entitlements file both need it.

## 8. Building and testing

There is no macOS CI. The Linux CI compiles all Kotlin for iOS (`compileKotlinIosArm64`,
`compileKotlinIosSimulatorArm64`) and runs the common tests on the JVM. A Mac is needed for the
framework link, the Swift shell, the simulator and devices.

Requirements on the Mac: Xcode 16 or newer with an iOS simulator runtime, a JDK 17 or newer to start
Gradle (Gradle provisions the JDK the build runs on), and [XcodeGen](https://github.com/yonaskolb/XcodeGen)
to generate the Xcode project from `apps/ios/project.yml` (the `.xcodeproj` is not committed).

`apps/ios/build.sh` runs every step below:

| Command | What it does |
|---|---|
| `build.sh test` | Every common Kotlin test, on the iOS simulator (`./gradlew iosSimulatorArm64Test`) |
| `build.sh build` | Generates the Xcode project and builds the app for the simulator |
| `build.sh run` | Builds, installs and launches the app on a simulator |
| `build.sh all` | `test`, then `run` |
| `build.sh uitest` | The XCUITest smoke tests (`apps/ios/TaoPlayerUITests`) on the simulator |
| `build.sh device` | Builds, installs and launches the app on a connected iPhone |
| `build.sh device-test` | The XCUITest smoke tests on a connected iPhone |
| `build.sh music DIR` | Copies the audio files in `DIR` into the app's folder on the iPhone |

`SIMULATOR` and `DEVICE` pick the simulator or the iPhone by name (or UDID). The Xcode build runs
Gradle itself (`embedAndSignAppleFrameworkForXcode` in a pre-build script), so after
`xcodegen generate` the app can also be built and run from Xcode.

### 8.1 Simulator

`build.sh run` prints the app's Documents folder in the simulator; copy test music there and tap
rescan in the library drawer.

### 8.2 iPhone

An iPhone connected to the Mac can be built for, tested and driven from the command line, so the
tests run without anyone at the Mac: `build.sh device` installs and launches the app,
`build.sh device-test` runs the XCUITest suite on the phone, and `build.sh music DIR` fills its
library (`xcrun devicectl`). After the one-time setup below, none of these asks for a click.

One-time setup, done by the owner of the phone and of the Apple account:

1. **Apple account in Xcode:** Xcode > Settings > Accounts, add the Apple ID. A free Apple ID gives
   a Personal Team that can sign for your own devices; a paid developer account works the same way
   without the limits below.
2. **Team id:** put it in `apps/ios/Config/Local.xcconfig` (not committed):
   `DEVELOPMENT_TEAM = <team id>`. With a Personal Team that cannot register
   `com.yantaodi.taoplayer.oss`, also set `TAO_BUNDLE_ID = <your own reverse-domain id>`.
3. **Trust the Mac:** connect the iPhone by cable, unlock it and tap Trust, then enter the passcode.
4. **Developer Mode** (iOS 16 and newer): Settings > Privacy & Security > Developer Mode, turn it on;
   the iPhone restarts and asks to confirm. The setting appears after the iPhone has been connected
   to Xcode once.
5. **Trust the developer** (Personal Team only): after the first install, Settings > General >
   VPN & Device Management, tap the developer certificate and Trust.

After that the phone can stay connected by cable, or be paired for network use in Xcode's Devices
window (Connect via network) and stay on the same Wi-Fi. Keep it unlocked while UI tests run, and
set Auto-Lock to Never for long runs.

Limits of a free Personal Team: the signing profile lasts 7 days (the next `build.sh device`
renews it), at most 3 of your own apps on a device, and no CarPlay entitlement, so CarPlay stays a
simulator test.

The XCUITest suite is a smoke test: it launches the app in English, checks that the Play, Next and
Library controls are there, taps Play on an empty library and brings the app back from the
background. The checks below that need ears or a car are still done by hand.

### 8.3 Checks for a first run

In the simulator and then on an iPhone:

1. The app starts on the stage with an empty library and the "add music in the Files app" status.
2. After copying files into Documents and tapping rescan, the library drawer lists them; tapping a
   track plays it; pause, next, previous, seek, shuffle and repeat work from the HUD.
3. Lock the screen: playback continues, and the lock screen controls work.
4. A call or Siri interrupts and resumes playback; unplugging headphones pauses.
5. Simulator CarPlay window: the three tabs list the library, a track plays and Now Playing shows it.
6. A file that iOS cannot decode (APE, WMA) is skipped with the notice.
7. On a narrow iPhone in portrait, the HUD shows the whole "No track selected" (two lines if needed).

## 9. Milestones

| | What | Needs a Mac |
|---|---|---|
| I1 | Skeleton: modules, Xcode project, engine, Documents source, stage host, Now Playing, CarPlay tabs | Done: builds, runs in the simulator |
| I2 | Tags and artwork, picked folders (USB drives through Files), demo tracks shared, settings persisted (DataStore), Chinese strings, license screen | Run |
| I3 | Aurora on Metal (`StageRenderView` iOS actual), gapless playback | Run, performance on an iPhone |
| I4 | CarPlay on a real car (needs Apple's CarPlay audio entitlement), README "iOS: supported" | iPhone, car |

## 10. Decisions

Decided:

1. **No FFmpeg on iOS** (section 6).
2. **GitHub only:** the open-source edition is not distributed through the App Store or TestFlight.
3. **Minimum iOS version:** iOS 16 (every iPhone since the XS / XR).

Open:

1. **Apple developer team** for iPhone builds (section 8.2). The CarPlay audio entitlement is
   requested by the account holder when CarPlay on a real car is wanted.
