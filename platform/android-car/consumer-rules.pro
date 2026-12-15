# Optional AAOS platform library accessed via reflection in CarUxRestrictionsObserver
-dontwarn android.car.**
-keep class com.yantaodi.taoplayer.feature.cartemplates.TaoCarAppService { *; }
-keep class com.yantaodi.taoplayer.feature.cartemplates.TaoCarSession { *; }

# Car App Library parcelables cross IPC by class name. Older templates hosts (Honda IVI, Android 11)
# put an androidx.car.app.serialization.Bundleable in the CarAppService bind intent extras; R8
# renamed it, CarAppService.onBind() -> Bundle.containsKey() unparcelled the extras and the release
# build crashed with BadParcelableException (ClassNotFoundException ... Bundleable).
-keepnames class androidx.car.app.** implements android.os.Parcelable
-keepclassmembers class androidx.car.app.** implements android.os.Parcelable {
    public static final ** CREATOR;
}
