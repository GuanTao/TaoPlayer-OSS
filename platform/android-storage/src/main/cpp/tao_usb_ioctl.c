/*
 * Copyright 2026 Yantao Digital Intelligence Inc
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

/*
 * Replacement for libaums 0.10.0's prebuilt libusb-lib.so.
 *
 * The published libusb-lib.so exports Java_me_jahnen_libaums_usb_AndroidUsbCommunication_* while the
 * class is me.jahnen.libaums.core.usb.AndroidUsbCommunication, so its native USB stall recovery
 * (resetUsbDeviceNative / clearHaltNative) never bound on any device: the first endpoint stall threw
 * UnsatisfiedLinkError. The prebuilt is also 4 KB page aligned, which Google Play rejects and which
 * cannot load on 16 KB page-size devices.
 *
 * This library binds the same two ioctls to the real class with RegisterNatives from JNI_OnLoad, so
 * no symbol naming has to match. It is linked 16 KB aligned (see CMakeLists.txt). The prebuilt
 * libusb-lib.so / liberrno-lib.so are excluded from the APK; libaums catches UnsatisfiedLinkError
 * when loading them.
 *
 * Native logic adapted from libaums (Apache License 2.0, https://github.com/magnusja/libaums).
 */
#include <errno.h>
#include <jni.h>
#include <linux/usbdevice_fs.h>
#include <string.h>
#include <sys/ioctl.h>
#include <android/log.h>

#define TAG "TaoUsbIoctl"
#define TARGET_CLASS "me/jahnen/libaums/core/usb/AndroidUsbCommunication"

static jboolean reset_usb_device(JNIEnv *env, jobject thiz, jint fd) {
    (void) env;
    (void) thiz;
    int ret = ioctl(fd, USBDEVFS_RESET);
    if (ret < 0) {
        __android_log_print(ANDROID_LOG_ERROR, TAG, "ioctl USBDEVFS_RESET error %d, %s", errno, strerror(errno));
    }
    return ret == 0 ? JNI_TRUE : JNI_FALSE;
}

static jboolean clear_halt(JNIEnv *env, jobject thiz, jint fd, jint endpoint) {
    (void) env;
    (void) thiz;
    unsigned int ep = (unsigned int) endpoint;
    int ret = ioctl(fd, USBDEVFS_CLEAR_HALT, &ep);
    if (ret < 0) {
        __android_log_print(ANDROID_LOG_ERROR, TAG, "ioctl USBDEVFS_CLEAR_HALT error %d, %s", errno, strerror(errno));
    }
    return ret == 0 ? JNI_TRUE : JNI_FALSE;
}

static const JNINativeMethod kMethods[] = {
    {"resetUsbDeviceNative", "(I)Z", (void *) reset_usb_device},
    {"clearHaltNative", "(II)Z", (void *) clear_halt},
};

JNIEXPORT jint JNI_OnLoad(JavaVM *vm, void *reserved) {
    (void) reserved;
    JNIEnv *env = NULL;
    if ((*vm)->GetEnv(vm, (void **) &env, JNI_VERSION_1_6) != JNI_OK) {
        return JNI_ERR;
    }
    jclass cls = (*env)->FindClass(env, TARGET_CLASS);
    if (cls == NULL) {
        // libaums missing / renamed (e.g. a future version): stay loaded, do not fail the app
        (*env)->ExceptionClear(env);
        __android_log_print(ANDROID_LOG_WARN, TAG, "%s not found; USB ioctl recovery not bound", TARGET_CLASS);
        return JNI_VERSION_1_6;
    }
    if ((*env)->RegisterNatives(env, cls, kMethods, sizeof(kMethods) / sizeof(kMethods[0])) != JNI_OK) {
        (*env)->ExceptionClear(env);
        __android_log_print(ANDROID_LOG_WARN, TAG, "RegisterNatives failed; USB ioctl recovery not bound");
    } else {
        __android_log_print(ANDROID_LOG_INFO, TAG, "USB ioctl recovery natives bound");
    }
    (*env)->DeleteLocalRef(env, cls);
    return JNI_VERSION_1_6;
}
