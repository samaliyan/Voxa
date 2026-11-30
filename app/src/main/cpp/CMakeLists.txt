cmake_minimum_required(VERSION 3.22.1)
project(voxa C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

set(WHISPER_DIR ${CMAKE_CURRENT_SOURCE_DIR}/whisper.cpp)
if (NOT EXISTS ${WHISPER_DIR}/CMakeLists.txt)
    message(FATAL_ERROR "whisper.cpp source is missing. Run scripts/fetch_native.sh first.")
endif()

# ggml is built as shared libraries with one CPU backend per instruction-set level
# (libggml-cpu-android_armv8.0_1.so … armv9). At run time the best one for the phone's
# processor is loaded (Whisper.loadBackends), so the app is fast on new phones and still
# runs on old ones.
set(BUILD_SHARED_LIBS     ON  CACHE BOOL "" FORCE)
set(GGML_BACKEND_DL       ON  CACHE BOOL "" FORCE)
set(GGML_CPU_ALL_VARIANTS ON  CACHE BOOL "" FORCE)
set(GGML_NATIVE           OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP           OFF CACHE BOOL "" FORCE)
set(GGML_CCACHE           OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_TESTS    OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_SERVER   OFF CACHE BOOL "" FORCE)
set(WHISPER_SDL2           OFF CACHE BOOL "" FORCE)
set(WHISPER_CURL           OFF CACHE BOOL "" FORCE)

# Android loads libraries by their plain names (libwhisper.so, not libwhisper.so.1).
set(CMAKE_PLATFORM_NO_VERSIONED_SONAME ON)
add_subdirectory(${WHISPER_DIR} whisper)
# Parakeet (another speech model in the same source tree) is not used.
if (TARGET parakeet)
    set_target_properties(parakeet PROPERTIES EXCLUDE_FROM_ALL TRUE)
endif()

add_library(voxa SHARED whisper_jni.cpp)
target_include_directories(voxa PRIVATE ${WHISPER_DIR}/include ${WHISPER_DIR}/ggml/include)
target_compile_options(voxa PRIVATE -O2 -Wall -Wextra -fvisibility=hidden)
if (ANDROID)
    find_library(LOG_LIB log)
    target_link_libraries(voxa PRIVATE whisper ggml ggml-base ${LOG_LIB})
else()
    # host build for tests/native (desktop JVM)
    target_link_libraries(voxa PRIVATE whisper ggml ggml-base)
endif()
