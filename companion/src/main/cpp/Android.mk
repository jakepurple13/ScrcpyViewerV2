# libhevtunnel.so: the vendored hev-socks5-tunnel (patched, see patches/) with
# our JNI glue (tunnel_jni.c) instead of hev's src/hev-jni.c. Built by
# companion/build.gradle.kts through externalNativeBuild { ndkBuild }. The
# static libraries come from hev's own third-part makefiles, unchanged; the
# shared library mirrors hev's Android.mk "Shared library build" block.

TOP_PATH := $(call my-dir)
HEV_PATH := $(TOP_PATH)/hev-socks5-tunnel

include $(HEV_PATH)/third-part/yaml/Android.mk
include $(HEV_PATH)/third-part/lwip/Android.mk
ENABLE_MEMALLOC_SLICE := 0
include $(HEV_PATH)/third-part/hev-task-system/Android.mk

LOCAL_PATH := $(TOP_PATH)
SRCDIR := $(HEV_PATH)/src
# hev's build.mk asks git for the revision; the vendored copy has no .git.
REV_ID := 2.20.0
include $(HEV_PATH)/build.mk

HEV_SRC := $(filter-out $(SRCDIR)/hev-jni.c,$(SRCFILES))

include $(CLEAR_VARS)
LOCAL_MODULE := hevtunnel
LOCAL_SRC_FILES := $(patsubst $(LOCAL_PATH)/%,%,$(HEV_SRC)) tunnel_jni.c
LOCAL_C_INCLUDES := \
    $(HEV_PATH)/src \
    $(HEV_PATH)/src/misc \
    $(HEV_PATH)/src/core/include \
    $(HEV_PATH)/third-part/yaml/include \
    $(HEV_PATH)/third-part/lwip/src/include \
    $(HEV_PATH)/third-part/lwip/src/ports/include \
    $(HEV_PATH)/third-part/hev-task-system/include
LOCAL_CFLAGS += -DFD_SET_DEFINED -DSOCKLEN_T_DEFINED -DENABLE_LIBRARY
LOCAL_CFLAGS += -fno-stack-clash-protection $(VERSION_CFLAGS)
LOCAL_STATIC_LIBRARIES := yaml lwip hev-task-system
LOCAL_LDLIBS := -llog
LOCAL_LDFLAGS += -Wl,-z,max-page-size=16384 -Wl,-z,common-page-size=16384
include $(BUILD_SHARED_LIBRARY)
