# codec:ffmpeg-android

两个用途：
- **播放**：解码车机系统没有解码器的格式：ALAC、APE（Monkey's Audio）、WMA（v1 / v2 / Pro / Lossless）。MP3、AAC、FLAC、Vorbis、Opus 仍由车机系统解码器（MediaCodec）播放；FFmpeg 渲染器排在系统解码器之后，只有系统解不了这四种格式时才兜底。
- **离线曲目分析**（供扩展模块使用）：除 AAC 外全部可以用 FFmpeg 解码。它在应用进程里运行，比系统软件解码器快得多（模拟器上解 15 秒 MP3：0.25 秒对 1.5 秒）。AAC 不编进来：AAC 仍有专利许可问题，车机自带的解码器已获授权。

全部格式见 [`docs/SUPPORTED_FORMATS.md`](../../docs/SUPPORTED_FORMATS.md)。

## 组成

| 部分 | 说明 |
|---|---|
| `ffmpeg-android/` | 预编译的 FFmpeg 7.1.1（n7.1.1）共享库，4 个 ABI，只开了 10 个解码器（alac、ape、wmav1、wmav2、wmapro、wmalossless、mp3、flac、vorbis、opus）和 swresample，没有 demuxer。由 `build_ffmpeg.sh` 生成 |
| `src/main/cpp/ffmpeg_jni.cc` | JNI 桥，来自 Media3 1.11.1 `decoder_ffmpeg`，有改动（见下） |
| `FfmpegAudioRenderer` / `FfmpegAudioDecoder` / `FfmpegLibrary` | 同上，来自 Media3（Apache 2.0），包名改了，解码器列表与 `build_ffmpeg.sh` 一致 |
| `ApeExtractor` | APE 容器，移植自 FFmpeg `libavformat/ape.c` 的分包逻辑 |
| `AsfExtractor` | ASF 容器（WMA），参考 FFmpeg `libavformat/asfdec_f.c` |
| `TaoExtractorsFactory` | Media3 默认 extractor + 上面两个 |

对 Media3 JNI 的改动：
- 把 APE / WMA 需要的参数传给解码器（采样率、声道、block_align、bits_per_coded_sample、码率）。参数块放在 `initializationData[1]`，只对 APE / WMA 解析（Vorbis / Opus 的第二项是别的数据）。
- 修了 Media3 的一个 bug：一个包的输出超出缓冲区、需要扩容时，后面的子帧会从新缓冲区开头写起，覆盖前面的数据（APE 每帧 7 万多个采样，必然触发）。
- 子帧解码出错时保留出错前已解出的音频（截断文件的最后一帧），和 FFmpeg 命令行一致。
- FFmpeg 自己的警告和错误输出到 logcat（tag `ffmpeg`）。

## 重新编译 FFmpeg

```sh
git clone --depth 1 --branch n7.1.1 https://github.com/FFmpeg/FFmpeg.git /tmp/ffmpeg
codec/ffmpeg-android/build_ffmpeg.sh /tmp/ffmpeg [ndk 目录]
```

macOS 或 Linux 都可以。Windows 上用 WSL，并下载 Linux 版 NDK r28c（`android-ndk-r28c-linux.zip`，与项目的 28.2.13676358 相同）。

每个 ABI 的库体积（strip 后）：

| ABI | 6 个解码器 | 10 个解码器 | 增加 |
|---|---|---|---|
| arm64-v8a | 1,335 KB | 1,541 KB | +206 KB |
| armeabi-v7a | 1,158 KB | 1,360 KB | +202 KB |
| x86_64 | 1,390 KB | 1,627 KB | +238 KB |
| x86 | 1,418 KB | 1,658 KB | +241 KB |

增加的全部在 `libavcodec.so`。

## 测试

`CodecDecodeTest`（instrumented）用 FFmpeg FATE 样本走一遍和播放器相同的 extractor + 解码器，与 FFmpeg 的参考结果对比：
ALAC、APE 3.80 / 3.94 / 3.99 逐位一致；APE 定位后的输出与完整解码的对应段一致；WMA 检查解码、时长、非静音、定位。

```sh
codec/ffmpeg-android/fetch_test_samples.sh          # 样本下载到 build/codec-samples，不入库
./gradlew :codec:ffmpeg-android:connectedDebugAndroidTest
```

## 许可

FFmpeg 及按 FFmpeg 移植的代码按 LGPL 2.1+ 授权，全文见同目录的 [`LICENSE`](LICENSE)；本模块其余文件按 Apache 2.0 授权，见仓库根目录的 [`LICENSE`](../../LICENSE) 和 [`NOTICE`](../../NOTICE)。

- FFmpeg 按 **LGPL 2.1 或更高版本** 授权。这里只启用了 LGPL 部分（没有 `--enable-gpl` / `--enable-nonfree`），并且以独立的共享库（`libavcodec.so`、`libavutil.so`、`libswresample.so`）动态链接，用户可以替换成自己编译的版本。
- 分发应用时需要：在应用或商店说明里注明使用了 FFmpeg 及其 LGPL 许可，并提供对应版本的 FFmpeg 源码（或获取方式）和 `build_ffmpeg.sh`。
- 来自 Media3 的 Java / C++ 文件按 Apache 2.0 授权，文件头保留了原版权声明并注明了修改。
- `ApeExtractor` / `AsfExtractor` 是按 FFmpeg 的逻辑重写的 Kotlin 代码（FFmpeg 源文件为 LGPL 2.1+）。
