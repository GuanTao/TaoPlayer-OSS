# Android Auto

Status: **in progress** (planned for a release after 1.0.0). This page records how the reference
app behaves under Android Auto today and how to test it.

## Test setup

- Phone: Pixel 8, Android 17 (API 37), Android Auto 18.2, connected to the computer by USB.
- Head unit: Desktop Head Unit (DHU) 2.0 from the Android SDK (`extras;google;auto`).
- App: the 1.0.0 reference APK (`com.yantaodi.taoplayer.oss`), installed with `adb install`.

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

Android Auto first probes `TaoCarAppService` as a `MediaBrowserService` (the app logs an
`enforceInterface() expected 'androidx.car.app.ICarApp'` warning once); this has no visible
effect.

## Results (2026-12-18)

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
  storage.
- The Now playing page uses the pane layout (Pause / Next buttons), not the media playback
  template; Android Auto's media template support is not detected the way the AAOS templates
  host is.
- The phone launcher opens the AAOS visualizer activity; a phone UI is still to be built
  (`apps:mobile`).
- During one voice session the phone's `surfaceflinger` crashed
  (`SurfaceFlinger::processDisplayChangesLocked`, `bad_variant_access`) and Android restarted its
  system process. The crash is in the platform, not in the app's process; it happened while
  Android Auto's virtual displays were changing. Not reproduced since.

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
