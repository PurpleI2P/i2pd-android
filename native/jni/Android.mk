LOCAL_PATH := $(call my-dir)
NATIVE_LOCAL_PATH := $(LOCAL_PATH)
include $(I2PD_DEPS_ROOT)/deps.mk

include $(CLEAR_VARS)
LOCAL_PATH := $(NATIVE_LOCAL_PATH)
LOCAL_MODULE := i2pd
LOCAL_CPP_FEATURES := rtti exceptions
LOCAL_C_INCLUDES += $(I2PD_C_INCLUDES)
LOCAL_STATIC_LIBRARIES := $(I2PD_STATIC_LIBRARIES)
LOCAL_LDLIBS := -lz -llog
# I2PD_VERSION from git describe of the submodule, see native/build.gradle.kts
ifneq ($(I2PD_GITVER),)
LOCAL_CPPFLAGS += -DGITVER=$(I2PD_GITVER)
endif

LOCAL_SRC_FILES := \
	jni_bridge.cpp \
	log_buffer.cpp \
	$(I2PD_SRC_FILES)

include $(BUILD_SHARED_LIBRARY)
