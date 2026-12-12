cmake_minimum_required(VERSION 3.22)
project(lunaria_image LANGUAGES C CXX)
set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
# Android TV 上 Debug 也走优化后的解码路径，保留调试符号。
set(CMAKE_POSITION_INDEPENDENT_CODE ON)
set(CMAKE_CXX_VISIBILITY_PRESET hidden)
set(CMAKE_VISIBILITY_INLINES_HIDDEN ON)
add_compile_options(-O2)
add_compile_definitions(NDEBUG)
add_link_options(-Wl,--gc-sections -Wl,--exclude-libs,ALL -Wl,--icf=safe)
set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
set(BUILD_TESTING OFF CACHE BOOL "" FORCE)
include(ImageSources.cmake)

# 只链接首帧解码、颜色管理和线程池，无需恢复原 JPEG 文件或导出元数据。
foreach(option TOOLS DEVTOOLS EXAMPLES JNI SJPEG OPENEXR BENCHMARK DOXYGEN MANPAGES
        TRANSCODE_JPEG BOXES HWY_AVX3_DL HWY_NEON_BF16 HWY_SVE HWY_SVE2 HWY_SVE2_128)
    set(JPEGXL_ENABLE_${option} OFF CACHE BOOL "" FORCE)
endforeach()
set(JPEGXL_ENABLE_SKCMS ON CACHE BOOL "" FORCE)
add_subdirectory("${source}/libjxl-0.13.0" jxl EXCLUDE_FROM_ALL)

# HEIF 使用内置 libde265，禁用外部插件、编码器、命令行工具及其他格式。
# ENABLE_DECODER 控制 libde265 的独立命令行工具，库的解码模块始终保留。
foreach(option ENABLE_DECODER ENABLE_ENCODER ENABLE_SDL ENABLE_AVX512 ENABLE_PLUGIN_LOADING
        BUILD_DOCUMENTATION WITH_EXAMPLES WITH_GDK_PIXBUF WITH_LIBSHARPYUV WITH_X264 WITH_X265
        WITH_OpenH264_DECODER WITH_AOM_DECODER WITH_AOM_ENCODER)
    set(${option} OFF CACHE BOOL "" FORCE)
endforeach()
set(de265_src "${source}/libde265-1.1.3")
set(heif_src "${source}/libheif-1.23.7")
add_subdirectory("${de265_src}" de265 EXCLUDE_FROM_ALL)
set(LIBDE265_INCLUDE_DIR "${de265_src}" CACHE PATH "" FORCE)
set(LIBDE265_LIBRARY de265 CACHE STRING "" FORCE)
target_include_directories(de265 PUBLIC "$<BUILD_INTERFACE:${CMAKE_CURRENT_BINARY_DIR}/de265>")
add_subdirectory("${heif_src}" heif EXCLUDE_FROM_ALL)

target_compile_options(heif PRIVATE -Os)
add_library(lunaria_image SHARED photo_decoder.cpp jpeg_xl.cpp heic.cpp resample.cpp)
target_include_directories(lunaria_image PRIVATE "${heif_src}/libheif/api" "${CMAKE_CURRENT_BINARY_DIR}/heif")
target_link_libraries(lunaria_image PRIVATE jxl_dec-internal jxl_threads jxl_cms heif jnigraphics log)
