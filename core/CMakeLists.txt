cmake_minimum_required(VERSION 3.22.1)

# Android/bionic 不会把 DT_NEEDED 里的 libX.so.0 回退匹配到 APK 内的 libX.so。
# 开启该平台变量后 CMake 不再生成版本化 SONAME（文件与 SONAME 均为 libX.so），
# 链接方记录的依赖名即为 libX.so，可在 APK lib 目录按文件名解析。
# 必须在 project() 之前设置。
set(CMAKE_PLATFORM_NO_VERSIONED_SONAME ON)

# RAL: 不生成 RUNPATH/RPATH。APK 内库由 bionic 按文件名在应用 nativeLibraryDir 解析，
# 构建机的绝对路径在设备上无效，残留会导致 libmain.so 加载失败。
set(CMAKE_SKIP_RPATH TRUE)
set(CMAKE_SKIP_BUILD_RPATH TRUE)
set(CMAKE_SKIP_INSTALL_RPATH TRUE)
set(CMAKE_BUILD_WITH_INSTALL_RPATH TRUE)

project("main")

# =========================
# 基础配置
# =========================
set(CMAKE_C_STANDARD 11)
set(CMAKE_CXX_STANDARD 20)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)

# =========================
# libs 根目录
# =========================
set(LIBS_DIR ${CMAKE_SOURCE_DIR}/libs)

include(cmake/Gl4esOptions.cmake)

add_subdirectory(${LIBS_DIR}/dotnethost)
add_subdirectory(${LIBS_DIR}/dobby)
add_subdirectory(${LIBS_DIR}/spdlog-1.17.0)

# =========================
add_library(${CMAKE_PROJECT_NAME} SHARED
        src/logger.cpp
        src/jni_entry.cpp
        src/dotnet/corehost_hooks.cpp
        src/dotnet/dotnet_launcher.cpp
        src/mono/mono_launcher.cpp
        src/native_stdio.cpp
        src/shared_envvars.cpp
        src/thread_affinity_manager.cpp
)

target_link_libraries(${CMAKE_PROJECT_NAME}
        android
        dotnethost
        dobby
        spdlog::spdlog
        ${CXX_SHARED_LIB}
)

target_include_directories(${CMAKE_PROJECT_NAME} PRIVATE
        ${DOTNETHOST_SOURCE_DIR}/include
        ${CMAKE_SOURCE_DIR}/liblinkernsbypass
        ${CMAKE_CURRENT_SOURCE_DIR}
        includes
)
