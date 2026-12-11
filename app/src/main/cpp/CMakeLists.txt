cmake_minimum_required(VERSION 3.22)
project(btrleveldb C CXX)

set(CMAKE_CXX_STANDARD 17)

# ── leveldb-mcpe（Mojang 魔改版）──────────────────────────────
# 构建前执行：
#   git clone https://github.com/protolambda/leveldb-mcpe.git src/main/cpp/leveldb-mcpe
set(LEVELDB_DIR ${CMAKE_CURRENT_SOURCE_DIR}/leveldb-mcpe)

file(GLOB LEVELDB_SOURCES
    ${LEVELDB_DIR}/db/*.cc
    ${LEVELDB_DIR}/helpers/memenv/*.cc
    ${LEVELDB_DIR}/table/*.cc
    ${LEVELDB_DIR}/util/*.cc
)
list(FILTER LEVELDB_SOURCES EXCLUDE REGEX ".*_test\\.cc|.*_bench\\.cc|.*windows.*")

add_library(btrleveldb SHARED
    leveldb-jni.cpp
    ${LEVELDB_SOURCES}
)

target_include_directories(btrleveldb PRIVATE
    ${LEVELDB_DIR}/include
    ${LEVELDB_DIR}
)

# MCPE 定制：zlib 压缩（未内建 zlib 的环境可用 miniz 替代）
find_package(ZLIB QUIET)
if(ZLIB_FOUND)
    target_link_libraries(btrleveldb PRIVATE ZLIB::ZLIB)
endif()

target_link_libraries(btrleveldb PRIVATE log android)
