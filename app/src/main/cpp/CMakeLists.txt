cmake_minimum_required(VERSION 3.22)
project(btrleveldb C CXX)

set(CMAKE_CXX_STANDARD 17)

# ── leveldb-mcpe（已 vendor：Mojang 魔改版镜像）────────────────
set(LEVELDB_DIR ${CMAKE_CURRENT_SOURCE_DIR}/leveldb-mcpe)

# zlib 头 shim：fork 内部以 <zlib/zlib.h> 引用，NDK sysroot 直接提供 <zlib.h>
file(MAKE_DIRECTORY ${CMAKE_CURRENT_BINARY_DIR}/zlib-include/zlib)
file(CREATE_LINK
    ${ANDROID_SYSROOT}/usr/include/zlib.h
    ${CMAKE_CURRENT_BINARY_DIR}/zlib-include/zlib/zlib.h
    COPY_ON_ERROR)

file(GLOB LEVELDB_SOURCES
    ${LEVELDB_DIR}/db/*.cc
    ${LEVELDB_DIR}/helpers/memenv/*.cc
    ${LEVELDB_DIR}/table/*.cc
    ${LEVELDB_DIR}/util/*.cc
    ${LEVELDB_DIR}/port/*.cc
)
# 排除测试/基准/Windows 与 Boost 专用实现/与 fork 改版 Options 不匹配的 C API
list(FILTER LEVELDB_SOURCES EXCLUDE REGEX ".*_test\\.cc|.*_bench\\.cc|.*port_win\\.cc|.*port_example.*|.*windows.*|.*/db/c\\.cc|.*/env_boost\\.cc|.*/env_win\\.cc")

add_library(btrleveldb SHARED
    leveldb-jni.cpp
    ${LEVELDB_SOURCES}
)

# DLLX 是 fork 的 Windows 导出宏，POSIX 构建下置空
target_compile_definitions(btrleveldb PRIVATE DLLX= LEVELDB_PLATFORM_POSIX=1 OS_ANDROID=1)
target_compile_options(btrleveldb PRIVATE -Wno-error -w)

target_include_directories(btrleveldb PRIVATE
    ${LEVELDB_DIR}/include
    ${LEVELDB_DIR}
    ${CMAKE_CURRENT_BINARY_DIR}/zlib-include
)

# NDK sysroot 自带 libz
target_link_libraries(btrleveldb PRIVATE z log android)
