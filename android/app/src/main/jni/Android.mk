LOCAL_PATH := $(call my-dir)
C2 := $(LOCAL_PATH)/../../../../../codec2
include $(CLEAR_VARS)
LOCAL_MODULE := c2jni
LOCAL_C_INCLUDES := $(C2)
LOCAL_CFLAGS := -O2 -DCODEC2_MODE_EN_DEFAULT=0 -DCODEC2_MODE_1600_EN=1 -DCODEC2_MODE_2400_EN=1 -DCODEC2_MODE_3200_EN=1 -Wno-everything
LOCAL_SRC_FILES := c2jni.c $(filter-out %/c2alloc.c %/c2twid.c,$(wildcard $(C2)/*.c))
LOCAL_LDLIBS := -lm
include $(BUILD_SHARED_LIBRARY)
