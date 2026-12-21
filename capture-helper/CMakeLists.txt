# SPDX-License-Identifier: GPL-2.0-only
#
# Proxima capture helper: a separate program (not linked into the app) that drives a
# Realtek RTL8812BU/RTL8822BU USB Wi-Fi adapter in monitor mode through the OpenIPC
# devourer userspace driver and libusb, receive-only. The app hands it the adapter's
# USB file descriptor over a local socket and reads received frames back.
#
# Licensed GPL-2.0-only because devourer is. Built by the :monitor Gradle module
# (task buildCaptureHelper) with the Android NDK for arm64-v8a, and packaged in the
# APK as lib/arm64-v8a/libproxima_capture.so so Android lets the app execute it.

cmake_minimum_required(VERSION 3.22)
project(proxima_capture C CXX)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)

# ---- libusb (LGPL-2.1-or-later), static ----
set(LIBUSB_DIR ${CMAKE_CURRENT_SOURCE_DIR}/libusb)
add_library(usb-1.0 STATIC
    ${LIBUSB_DIR}/libusb/core.c
    ${LIBUSB_DIR}/libusb/descriptor.c
    ${LIBUSB_DIR}/libusb/hotplug.c
    ${LIBUSB_DIR}/libusb/io.c
    ${LIBUSB_DIR}/libusb/sync.c
    ${LIBUSB_DIR}/libusb/strerror.c
    ${LIBUSB_DIR}/libusb/os/linux_usbfs.c
    ${LIBUSB_DIR}/libusb/os/events_posix.c
    ${LIBUSB_DIR}/libusb/os/threads_posix.c
    ${LIBUSB_DIR}/libusb/os/linux_netlink.c)
target_include_directories(usb-1.0
    PRIVATE ${LIBUSB_DIR}/android ${LIBUSB_DIR}/libusb ${LIBUSB_DIR}/libusb/os
    PUBLIC ${LIBUSB_DIR}/libusb)
target_compile_options(usb-1.0 PRIVATE -fvisibility=hidden -pthread -w)
target_link_libraries(usb-1.0 PUBLIC log)
# devourer includes <libusb.h>; some sources include <libusb-1.0/libusb.h>
file(MAKE_DIRECTORY ${CMAKE_CURRENT_BINARY_DIR}/inc/libusb-1.0)
configure_file(${LIBUSB_DIR}/libusb/libusb.h ${CMAKE_CURRENT_BINARY_DIR}/inc/libusb-1.0/libusb.h COPYONLY)
target_include_directories(usb-1.0 PUBLIC ${CMAKE_CURRENT_BINARY_DIR}/inc)

# ---- devourer (GPL-2.0-only): only the RTL8822BU/RTL8812BU (Jaguar2 8822B) backend ----
set(DEVOURER_JAGUAR1       OFF CACHE BOOL "" FORCE)
set(DEVOURER_8814          OFF CACHE BOOL "" FORCE)
set(DEVOURER_JAGUAR2_8822B ON  CACHE BOOL "" FORCE)
set(DEVOURER_JAGUAR2_8821C OFF CACHE BOOL "" FORCE)
set(DEVOURER_JAGUAR3_8822C OFF CACHE BOOL "" FORCE)
set(DEVOURER_JAGUAR3_8822E OFF CACHE BOOL "" FORCE)
set(DEVOURER_8733B         OFF CACHE BOOL "" FORCE)
set(DEVOURER_KESTREL_8852B OFF CACHE BOOL "" FORCE)
set(DEVOURER_KESTREL_8852C OFF CACHE BOOL "" FORCE)
set(DEVOURER_PCIE          OFF CACHE BOOL "" FORCE)
set(DEVOURER_MT7612U       OFF CACHE BOOL "" FORCE)
set(DEVOURER_MT76X0U       OFF CACHE BOOL "" FORCE)
set(DEVOURER_LOG_MAX_LEVEL "INFO" CACHE STRING "" FORCE)
add_subdirectory(devourer EXCLUDE_FROM_ALL)
target_compile_options(devourer PRIVATE -w)

# ---- the helper executable, named like a shared library so the APK packages it ----
add_executable(proxima_capture src/main.cpp)
target_link_libraries(proxima_capture PRIVATE devourer usb-1.0 log)
target_compile_options(proxima_capture PRIVATE -Wall -Wextra)
target_link_options(proxima_capture PRIVATE -Wl,--gc-sections -Wl,--build-id=sha1)
set_target_properties(proxima_capture PROPERTIES PREFIX "lib" OUTPUT_NAME "proxima_capture" SUFFIX ".so")
