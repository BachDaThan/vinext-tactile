cmake_minimum_required(VERSION 3.22.1)
project(vinext_tactile LANGUAGES C CXX)

set(VT_NATIVE_DIR "${CMAKE_CURRENT_SOURCE_DIR}/../../../../../native")

add_library(
    vinext_tactile
    SHARED
    jni_bridge.cpp
    "${VT_NATIVE_DIR}/src/vt_one_euro.c"
    "${VT_NATIVE_DIR}/src/vt_lif_fifo.c"
    "${VT_NATIVE_DIR}/src/vt_pino_thermal.c"
    "${VT_NATIVE_DIR}/src/vt_dbscan_policy.c"
    "${VT_NATIVE_DIR}/src/vt_safety.c"
    "${VT_NATIVE_DIR}/src/vt_afk_guard.c"
    "${VT_NATIVE_DIR}/src/vt_ghost_mirror.c"
    "${VT_NATIVE_DIR}/src/vt_mezo.c"
    "${VT_NATIVE_DIR}/src/vt_heat_hyst.c"
    "${VT_NATIVE_DIR}/src/vt_engine.c"
    "${VT_NATIVE_DIR}/src/vt_pq_verify.c"
    "${VT_NATIVE_DIR}/src/vt_wasm_vm.c"
)

target_include_directories(
    vinext_tactile
    PRIVATE
    "${VT_NATIVE_DIR}/include"
)

set_target_properties(vinext_tactile PROPERTIES
    C_STANDARD 11
    C_STANDARD_REQUIRED ON
    C_EXTENSIONS OFF
    CXX_STANDARD 17
    CXX_STANDARD_REQUIRED ON
)

target_compile_options(
    vinext_tactile
    PRIVATE
    -O3
    -Wall
    -Wextra
    -Werror
    -fvisibility=hidden
    $<$<COMPILE_LANGUAGE:CXX>:-fno-exceptions -fno-rtti>
)

# Android 15/16 16 KB page-size alignment compliance
target_link_options(
    vinext_tactile
    PRIVATE
    "-Wl,-z,max-page-size=16384"
    "-Wl,-z,common-page-size=16384"
)

target_link_libraries(
    vinext_tactile
    PRIVATE
    log
    m
)
