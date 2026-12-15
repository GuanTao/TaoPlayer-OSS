# TaoPlayer 支持的音频格式

> 最后更新：2026-12-06。解码方式见下表“解码器”一列。FFmpeg 模块说明见 [`codec/ffmpeg-android/README.md`](../codec/ffmpeg-android/README.md)。

## 格式一览

| 编码 | 文件扩展名 | 类型 | 解码器 | 列表标记 | 备注 |
|---|---|---|---|---|---|
| MP3 | `.mp3` | 有损 | 车机系统（MediaCodec） | `MP3` | |
| AAC（LC / HE-AAC） | `.m4a` `.aac` | 有损 | 车机系统 | `AAC` | `.m4a` 可能是 AAC 也可能是 ALAC：扫描时读文件头区分（见下） |
| FLAC | `.flac` | 无损 | 车机系统 | `FLAC` | 支持 24-bit |
| WAV（PCM） | `.wav` | 无损 | 不需要解码 | `PCM` | |
| Vorbis | `.ogg` | 有损 | 车机系统 | `OGG` | |
| Opus | `.opus` `.ogg` | 有损 | 车机系统 | `OPUS` | `.ogg` 里的 Opus 显示为 `OGG`（标记不读文件内容） |
| ALAC（Apple Lossless） | `.m4a` | 无损 | **TaoPlayer 自带 FFmpeg** | `ALAC` | |
| APE（Monkey's Audio） | `.ape` | 无损 | **TaoPlayer 自带 FFmpeg** | `APE` | 文件版本 3.80–3.99，全部压缩级别，16 / 24-bit；**只能从 U 盘播放**（见下） |
| WMA v1 / v2 | `.wma` | 有损 | **TaoPlayer 自带 FFmpeg** | `WMA` | 不支持 DRM 加密的文件 |
| WMA Pro | `.wma` | 有损 | **TaoPlayer 自带 FFmpeg** | `WMA` | 不支持 DRM 加密的文件 |
| WMA Lossless | `.wma` | 无损 | **TaoPlayer 自带 FFmpeg** | `WMA` | 不支持 DRM 加密的文件 |

- **车机系统解码器**：Android 自带的软件解码器（C/C++ 实现，运行在系统的隔离进程里）。车厂也可能提供硬件解码器，系统会优先使用。
- **TaoPlayer 自带 FFmpeg**：系统没有解码器的格式，由打包在应用里的 FFmpeg 7.1.1 解码（`:codec:ffmpeg-android`），不依赖车机系统版本。
  - 自带的 FFmpeg 也能解 MP3、FLAC、Vorbis、Opus。播放时仍优先用车机系统解码器，系统解不了时才由 FFmpeg 兜底。
  - 扩展模块做离线曲目分析时，除 AAC 外可以全部用 FFmpeg 解码，因为它更快；AAC 用车机系统解码器（专利许可）。

## 按来源区分

| 来源 | 扫描范围 |
|---|---|
| U 盘（USB 直连，FAT32） | 按扩展名扫描：`.mp3` `.flac` `.wav` `.m4a` `.aac` `.ogg` `.opus` `.ape` `.wma`。其他扩展名的文件不会出现在列表里 |
| 车机本地存储（系统媒体库） | 系统媒体库收录、标记为音乐且时长 ≥ 5 秒的文件。系统读不出 WMA 的时长，所以 WMA 不受时长限制。**系统媒体库不收录 `.ape`**，因此 APE 只能从 U 盘播放 |

## `.m4a` 的 AAC / ALAC 区分

`.m4a` 的扩展名和系统媒体库给的类型（`audio/mp4`）都分不出 AAC 和 ALAC。扫描时会读文件头里的编码标识（`Mp4AudioCodecSniffer`），只读几 KB，跳过音频数据和封面：

- U 盘：每个 `.m4a` 首次扫描时读一次，结果存在曲库缓存里，之后重扫不再读。
- 车机本地存储：每次扫描都读（本地闪存，开销很小）。
- 读不出来（文件损坏等）时按 AAC 显示，不影响播放。

## 输出与限制

- **输出位深**：所有格式统一按 16-bit PCM 输出，送入可视化分析和车机音频系统。24-bit 的 FLAC / APE 可以播放，但输出时转成 16-bit。
- **采样率**：按文件原始采样率输出，由车机音频系统重采样到硬件采样率。
- **不支持**：DRM 加密的 WMA，DSD（`.dsf` `.dff`），以及上面没有列出的扩展名（如 `.aiff` `.wv` `.tta`）。
- **截断或损坏的文件**：
  - 截断的 APE / WMA（拷贝中断等）：时长按实际存在的数据计算，播完已有部分就切下一首。其他格式由 Media3 解析，仍按文件头声明的时长，缺失部分会静音走完。
  - ALAC / APE / WMA 里零星的损坏数据包会被丢掉，继续播放；连续 5 秒都无法解码时放弃这一首，跳到下一首。
  - 完全无法识别的文件（空文件、不是音频）直接跳过。
