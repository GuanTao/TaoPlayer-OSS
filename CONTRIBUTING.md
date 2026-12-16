# Contributing to TaoPlayer

Thanks for your interest. Bug reports, fixes and new features are welcome.

## Before you start

- For anything larger than a small fix, open an issue first so the approach can be agreed on.
- Read [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md). Logic that is not tied to Android belongs in a
  `shared:*` module and must not use Android APIs; platform code goes in `platform:*`.

## Contributor License Agreement

Every contribution is accepted under the [TaoPlayer Contributor License Agreement](CLA.md).
Read it before you open your first pull request, and state in that pull request:

> I have read the TaoPlayer Contributor License Agreement and agree to it for this and my future
> contributions.

If you contribute on behalf of your employer, make sure you are allowed to and say so in the
pull request.

## Pull requests

1. Keep each pull request to one change, with tests where the change can be tested.
2. Every new source file starts with the Apache 2.0 header used in the other files
   (`Copyright 2026 Yantao Digital Intelligence Inc`). Files derived from other projects keep their original
   notices. Code ported from FFmpeg stays under the LGPL and lives in `codec/ffmpeg-android`.
3. Run the regression before you push:

   ```sh
   python tools/regression.py jvm build                          # no device needed
   python tools/regression.py all --serial emulator-5554         # with an AAOS emulator
   ```

   CI runs the unit tests, the iOS compile, the release build and lint. Changes to playback,
   storage or the media session should also pass the device layer.
4. Follow the Kotlin [coding conventions](https://kotlinlang.org/docs/coding-conventions.html)
   (`kotlin.code.style=official`).
