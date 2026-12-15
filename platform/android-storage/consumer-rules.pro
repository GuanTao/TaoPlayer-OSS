# TaoPlayer core:storage consumer ProGuard/R8 rules
# Also required by libtaousbioctl.so, which binds libaums' USB recovery natives
# (AndroidUsbCommunication.resetUsbDeviceNative / clearHaltNative) via RegisterNatives by name.
-keep class me.jahnen.libaums.** { *; }
