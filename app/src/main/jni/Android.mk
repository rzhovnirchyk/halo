LOCAL_PATH := $(call my-dir)
include $(CLEAR_VARS)
LOCAL_MODULE := halocap
LOCAL_SRC_FILES := halocap.cpp
LOCAL_CPPFLAGS := -O2 -fno-exceptions -fno-rtti -fno-threadsafe-statics -Wall
LOCAL_LDLIBS := -ldl
include $(BUILD_SHARED_LIBRARY)
