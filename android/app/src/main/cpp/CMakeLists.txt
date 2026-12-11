cmake_minimum_required(VERSION 3.22.1)
project(stemforge_android LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

set(SDENGINE_JNI ON CACHE BOOL "Build the Demucs JNI bridge" FORCE)
set(SDENGINE_JNI_CLASS "com/example/stemsplit/NativeEngine" CACHE STRING "JNI target class" FORCE)

# CMakeLists is in android/app/src/main/cpp; the engine submodule is android/third_party.
set(DEMUCs_ENGINE_DIR "${CMAKE_CURRENT_LIST_DIR}/../../../../third_party/demucs-android")
if(NOT EXISTS "${DEMUCs_ENGINE_DIR}/CMakeLists.txt")
    message(FATAL_ERROR "Demucs engine submodule missing. Run: git submodule update --init --recursive")
endif()

add_subdirectory("${DEMUCs_ENGINE_DIR}" "${CMAKE_CURRENT_BINARY_DIR}/demucs-engine")
