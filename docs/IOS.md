# TaoPlayer for iOS: technical design

Status: draft for review (milestone I1, the project skeleton). Nothing in `apps/ios` has been built
on a Mac yet; see [Building and testing](#8-building-and-testing).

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

Out of scope for the first release: the Apple Music library (DRM tracks cannot be decoded by the
app), APE and WMA (need FFmpeg, see section 6), streaming, iPad layouts, a watch app.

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
`MTAudioProcessingTap` per item. The engine also lets a later FFmpeg decoder feed PCM buffers into
the same node (section 6). The cost is that queueing, gapless handover and seeking are ours;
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

FLAC and ALAC are decoded by iOS itself, so the first release needs no FFmpeg. APE and WMA are the
only formats on the Android list that iOS cannot decode.

FFmpeg on iOS is possible (an `xcframework` built with only LGPL components, like
`codec/ffmpeg-android`), but the App Store is the open question. The LGPL 2.1 lets users replace the
library, and the App Store's terms restrict what users may do with an app; the Free Software
Foundation and others consider the two hard to reconcile, while LGPL apps such as VLC are on the
App Store. TaoPlayer's position is stronger than most because the whole app is open source and
anyone can rebuild it with a modified FFmpeg, but this is a legal judgment, not a technical one.

Proposal: ship I1 to I3 without FFmpeg (APE and WMA files are skipped with the usual "skipped bad
file" notice), and decide on FFmpeg before milestone I4. If it is added, it goes in a separate
`codec/ffmpeg-ios` module under the LGPL with the same notices as the Android module, decodes into
`AVAudioPCMBuffer`s for the same player node, and the app's license screen lists it.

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

```sh
# From the repository root
./gradlew iosSimulatorArm64Test                        # every common test, on the iOS simulator
./gradlew :apps:ios-shared:linkDebugFrameworkIosSimulatorArm64   # links TaoShared.framework

cd apps/ios
xcodegen generate                                      # writes TaoPlayer.xcodeproj
xcodebuild -project TaoPlayer.xcodeproj -scheme TaoPlayer \
  -destination 'platform=iOS Simulator,name=iPhone 16' -configuration Debug build
```

`apps/ios/build.sh` runs these steps (`test`, `build`, `run` or `all`, which also installs and
launches the app on a booted simulator).

The Xcode build runs Gradle itself (`embedAndSignAppleFrameworkForXcode` in a pre-build script),
so after `xcodegen generate` the app can also be built and run from Xcode. To put test music into
the simulator's Documents folder:

```sh
xcrun simctl boot 'iPhone 16'; open -a Simulator
xcrun simctl install booted <path to TaoPlayer.app from the build>
cp music/*.mp3 "$(xcrun simctl get_app_container booted com.yantaodi.taoplayer.oss data)/Documents/"
xcrun simctl launch booted com.yantaodi.taoplayer.oss
```

For a device, put the Apple developer team in `apps/ios/Config/Local.xcconfig` (not committed):

```
DEVELOPMENT_TEAM = <team id>
```

Checks for the first run, in the simulator and then on an iPhone:

1. The app starts on the stage with an empty library and the "add music in the Files app" status.
2. After copying files into Documents and tapping rescan, the library drawer lists them; tapping a
   track plays it; pause, next, previous, seek, shuffle and repeat work from the HUD.
3. Lock the screen: playback continues, and the lock screen controls work.
4. A call or Siri interrupts and resumes playback; unplugging headphones pauses.
5. Simulator CarPlay window: the three tabs list the library, a track plays and Now Playing shows it.
6. A file that iOS cannot decode (APE, WMA) is skipped with the notice.

## 9. Milestones

| | What | Needs a Mac |
|---|---|---|
| I1 | This skeleton: modules, Xcode project, engine, Documents source, stage host, Now Playing, CarPlay tabs | Build and first run |
| I2 | Tags and artwork, picked folders (USB drives through Files), demo tracks shared, settings persisted (DataStore), Chinese strings, license screen | Run |
| I3 | Aurora on Metal (`StageRenderView` iOS actual), gapless playback | Run, performance on device |
| I4 | FFmpeg decision (APE / WMA), CarPlay entitlement on device, TestFlight, README "iOS: supported" | Device, App Store Connect |

## 10. Decisions for the maintainer

1. **FFmpeg and the App Store** (section 6): ship the first release without FFmpeg, and decide before I4.
2. **Apple developer account**: the bundle id (`com.yantaodi.taoplayer.oss`, the Android app id) and
   the team for device builds; the CarPlay audio entitlement is requested by the account holder.
3. **Minimum iOS version**: iOS 16 (every iPhone since the XS / XR).
