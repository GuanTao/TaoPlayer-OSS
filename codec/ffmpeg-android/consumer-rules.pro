# Called from native code (ffmpeg_jni.cc registers natives on these classes by name)
-keep class com.yantaodi.taoplayer.core.ffmpeg.FfmpegAudioDecoder { *; }
-keep class com.yantaodi.taoplayer.core.ffmpeg.FfmpegLibrary { *; }
