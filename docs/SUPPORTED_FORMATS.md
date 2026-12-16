# Audio formats supported by TaoPlayer

> How each format is decoded is in the "Decoder" column below. The FFmpeg module is described in
> [`codec/ffmpeg-android/README.md`](../codec/ffmpeg-android/README.md).

## Formats

| Codec | File extensions | Type | Decoder | List badge | Notes |
|---|---|---|---|---|---|
| MP3 | `.mp3` | Lossy | Head unit system (MediaCodec) | `MP3` | |
| AAC (LC / HE-AAC) | `.m4a` `.aac` | Lossy | Head unit system | `AAC` | An `.m4a` can hold AAC or ALAC: the scan reads the file header to tell them apart (see below) |
| FLAC | `.flac` | Lossless | Head unit system | `FLAC` | 24-bit supported |
| WAV (PCM) | `.wav` | Lossless | No decoding needed | `PCM` | |
| Vorbis | `.ogg` | Lossy | Head unit system | `OGG` | |
| Opus | `.opus` `.ogg` | Lossy | Head unit system | `OPUS` | Opus in an `.ogg` file shows as `OGG` (the badge does not read the file) |
| ALAC (Apple Lossless) | `.m4a` | Lossless | **TaoPlayer's bundled FFmpeg** | `ALAC` | |
| APE (Monkey's Audio) | `.ape` | Lossless | **TaoPlayer's bundled FFmpeg** | `APE` | File versions 3.80–3.99, all compression levels, 16 / 24-bit; **plays from USB drives only** (see below) |
| WMA v1 / v2 | `.wma` | Lossy | **TaoPlayer's bundled FFmpeg** | `WMA` | DRM-protected files are not supported |
| WMA Pro | `.wma` | Lossy | **TaoPlayer's bundled FFmpeg** | `WMA` | DRM-protected files are not supported |
| WMA Lossless | `.wma` | Lossless | **TaoPlayer's bundled FFmpeg** | `WMA` | DRM-protected files are not supported |

- **Head unit system decoders**: Android's own software decoders (written in C/C++, running in an
  isolated system process). A car maker may also provide hardware decoders, which the system
  prefers.
- **TaoPlayer's bundled FFmpeg**: formats the system has no decoder for are decoded by the
  FFmpeg 7.1.1 packaged in the app (`:codec:ffmpeg-android`), independent of the head unit's
  system version.
  - The bundled FFmpeg can also decode MP3, FLAC, Vorbis and Opus. Playback still prefers the
    head unit's decoders; FFmpeg takes over only when the system cannot decode a file.
  - For offline track analysis, an extension module can decode every format except AAC with
    FFmpeg, because it is faster; AAC uses the head unit's decoder (patent licensing).

## By source

| Source | What is scanned |
|---|---|
| USB drive (direct USB, FAT32) | By extension: `.mp3` `.flac` `.wav` `.m4a` `.aac` `.ogg` `.opus` `.ape` `.wma`. Files with other extensions do not appear in the list |
| Head unit local storage (system media store) | Files the media store has indexed, marked as music and at least 5 seconds long. The system cannot read the duration of WMA files, so WMA is exempt from the length limit. **The media store does not index `.ape`**, so APE plays from USB drives only |

## Telling AAC from ALAC in `.m4a`

Neither the `.m4a` extension nor the type the media store reports (`audio/mp4`) distinguishes AAC
from ALAC. The scan reads the codec id from the file header (`Mp4AudioCodecSniffer`), only a few
KB, skipping the audio data and the cover art:

- USB drives: each `.m4a` is read once, on its first scan; the result is kept in the library
  cache and later rescans do not read it again.
- Head unit local storage: read on every scan (local flash, the cost is small).
- If the header cannot be read (a damaged file and so on), the file shows as AAC; playback is not
  affected.

## Output and limits

- **Output bit depth**: every format is output as 16-bit PCM to the visualizer analysis and the
  head unit's audio system. 24-bit FLAC and APE files play, but are converted to 16-bit on output.
- **Sample rate**: output at the file's own sample rate; the head unit's audio system resamples
  it to the hardware rate.
- **Not supported**: DRM-protected WMA, DSD (`.dsf` `.dff`), and extensions not listed above
  (such as `.aiff`, `.wv`, `.tta`).
- **Truncated or damaged files**:
  - Truncated APE / WMA (an interrupted copy and so on): the duration covers only the data that
    is present, and playback moves to the next track when it runs out. Other formats are parsed
    by Media3 and keep the duration the header declares; the missing part plays as silence.
  - Occasional damaged packets in ALAC / APE / WMA are dropped and playback continues; if nothing
    can be decoded for 5 seconds in a row, the track is abandoned and the next one plays.
  - Files that cannot be recognized at all (empty files, not audio) are skipped.
