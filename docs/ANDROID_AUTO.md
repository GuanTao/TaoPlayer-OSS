# Android Auto

Status: **supported** by the phone app (not in a release yet; 1.0.0 is AAOS only). This page
records how TaoPlayer behaves under Android Auto and how to test it.

The phone app is `apps:mobile` (`com.yantaodi.taoplayer.oss.mobile`). It has its own manifest
with no AAOS parts (no automotive features, `android.car` library, `CarAppActivity` or USB
forwarding), a phone screen with the aurora visualizer, and phone wording for the storage
strings. `apps:reference` stays the AAOS app.

## Test setup

- Phone: Pixel 8, Android 17 (API 37), Android Auto 18.2, connected to the computer by USB.
- Head unit: Desktop Head Unit (DHU) 2.0 from the Android SDK (`extras;google;auto`).
- App: first the 1.0.0 reference APK (`com.yantaodi.taoplayer.oss`), then the phone app
  (`./gradlew :apps:mobile:assembleDebug`), installed with `adb install`.

Steps:

1. Android Auto settings on the phone (`adb shell am start -a com.google.android.projection.gearhead.SETTINGS`):
   tap **Version** ten times and allow development settings.
2. **⋮ → Developer settings → Unknown sources**: on. Without it Android Auto hides apps that were
   not installed from Google Play.
3. **⋮ → Start head unit server**.
4. On the computer: `adb forward tcp:5277 tcp:5277`, then run `desktop-head-unit.exe` from
   `<sdk>/extras/google/auto`.

The DHU console takes commands on its standard input, among them `keycode media_play_pause`,
`keycode media_next`, `keycode media_previous` (steering wheel keys), `mic play <file.wav>`
(voice input from a 16 kHz mono WAV file), `night` / `day` and `restrict all` / `restrict none`.
`help` lists them all.

## How Android Auto runs the app

Android Auto 18.2 binds `TaoCarAppService` (Car App Library, `androidx.car.app.category.MEDIA`,
`minCarApiLevel` 6) and draws the app's own templates: the same `DrivingBrowseScreen` and Now
playing page as on AAOS while driving. Playback itself still goes through `TaoMediaLibraryService`
and its Media3 session, which Android Auto also uses for the home screen media card, the
steering wheel keys and voice commands.

### No visualizer on the Android Auto screen

The aurora visualizer that TaoPlayer shows on AAOS does not appear on an Android Auto car
screen, and this is a platform rule, not a missing feature:

- Under Android Auto the app runs on the phone, and the car screen only shows what Android Auto
  draws. Media apps may use only Google's templates: lists, buttons, cover art, title and
  artist. Drawing custom graphics on the car screen is open only to navigation apps (their map
  surface).
- On Android Automotive OS, TaoPlayer runs on the head unit's own system as a normal app, so it
  can draw the aurora visualizer itself while the car is parked.

The phone app therefore gives the car the template screens (browse, Now playing with cover art)
and the full playback features, and shows the aurora on the phone's own screen instead: behind
the header of the library, and full screen when you tap the player bar. It is the same OpenGL ES
3 renderer as on AAOS, driven by the same audio analysis and using the stored atmosphere
settings.

Android Auto first probes `TaoCarAppService` as a `MediaBrowserService` (the app logs an
`enforceInterface() expected 'androidx.car.app.ICarApp'` warning once); this has no visible
effect.

## Results with the reference app (2026-12-18)

| Check | Result |
| :--- | :--- |
| App appears in the Android Auto launcher | Pass (with Unknown sources on) |
| Browse: Folders, All tracks, Genres tabs | Pass |
| Play from a folder, Now playing page with cover art | Pass |
| Pause / Play / Next on the Now playing page | Pass |
| Steering wheel keys: play, pause, play/pause, next, previous | Pass |
| Voice: "pause" | Pass |
| Voice: "Play Over the Horizon on TaoPlayer OSS" (`playFromSearch`) | Pass |
| Home screen media card with title, artist and cover | Pass |

Findings:

- Track and folder subtitles say "Car local storage"; on a phone this should name the phone's
  storage. Fixed in the phone app.
- The Now playing page uses the pane layout (Pause / Next buttons), not the media playback
  template; Android Auto's media template support is not detected the way the AAOS templates
  host is.
- The phone launcher opens the AAOS visualizer activity. Fixed by the phone app's own screen.
- During one voice session the phone's `surfaceflinger` crashed
  (`SurfaceFlinger::processDisplayChangesLocked`, `bad_variant_access`) and Android restarted its
  system process. The crash is in the platform, not in the app's process; it happened while
  Android Auto's virtual displays were changing. Not reproduced since.

## Results with the phone app (2026-12-18)

| Check | Result |
| :--- | :--- |
| App appears in the Android Auto launcher | Pass (after the DHU reconnects; Android Auto reads the app list when it connects) |
| Subtitles and Now playing say "Phone storage" | Pass |
| Play from a folder, Now playing page with cover art | Pass |
| Steering wheel keys: play/pause | Pass |
| Voice: "Play Over the Horizon on TaoPlayer OSS" from paused | Pass |
| Phone screen: first start without permission shows the demo tracks and "Use music on this phone" | Pass |
| Phone screen: the system permission dialog, then the phone's music | Pass |
| Phone screen: Tracks and Folders tabs, play, pause, next, previous | Pass |
| Phone screen in Chinese ("手机本地存储") | Pass |
| Phone screen: aurora behind the header, full-screen aurora Now playing, Back to the library | Pass |
| Car screen after adding the aurora: browse, keys (play/pause, play, next), voice | Pass |

Notes:

- Storage status messages are built in the language the app runs in; after a language change
  they stay in the old language until the app restarts.
- After the app was force-stopped, the steering wheel keys did nothing until playback was started
  once from the car (here by voice); after that they worked both ways. Ordinary use does not
  force-stop the app.
- Removing or replacing the app while Android Auto is connected shows "has encountered an
  unexpected error" on the car screen until the app is opened again.

## Screenshots

DHU at its default 800 × 480 size.

| | |
| :--- | :--- |
| ![Launcher](images/android-auto/01-launcher.png) | Android Auto launcher entry |
| ![Folders](images/android-auto/02-browse-folders.png) | Browse, Folders tab |
| ![Folder](images/android-auto/03-folder.png) | A folder with Play all |
| ![Now playing](images/android-auto/04-now-playing.png) | Now playing |
| ![Paused](images/android-auto/05-paused.png) | Paused |
| ![Home card](images/android-auto/06-voice-home-card.png) | Home screen media card after a voice request |
| ![All tracks](images/android-auto/07-all-tracks.png) | All tracks tab |
| ![Genres](images/android-auto/08-genres.png) | Genres tab |
| ![Phone app folders](images/android-auto/09-phone-app-folders.png) | Phone app: Folders tab, "Phone storage" |
| ![Phone app now playing](images/android-auto/10-phone-app-now-playing.png) | Phone app: Now playing |

Phone screen of `apps:mobile` (Pixel 8, scaled to half size):

| | | |
| :---: | :---: | :---: |
| ![Phone screen](images/android-auto/11-phone-screen.png) | ![Demo tracks](images/android-auto/12-phone-screen-demo.png) | ![Chinese](images/android-auto/13-phone-screen-zh.png) |
| Phone storage | Demo tracks | Chinese |

| | |
| :---: | :--- |
| ![Aurora](images/android-auto/14-phone-aurora.png) | Full-screen aurora Now playing (tap the player bar). The car screen cannot show this; see [No visualizer on the Android Auto screen](#no-visualizer-on-the-android-auto-screen). |
