# StealthTranslate llama.cpp JNI build.
# Layout follows ggml-org/llama.cpp examples/llama.android (MIT).
cmake_minimum_required(VERSION 3.31.6)
project(stealthtranslate_llama LANGUAGES C CXX)

set(CMAKE_C_STANDARD 11)
set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

set(LLAMA_SRC "${CMAKE_CURRENT_LIST_DIR}/../../../../../../third_party/llama.cpp")
if(NOT EXISTS "${LLAMA_SRC}/CMakeLists.txt")
    # Fall back to the path relative to the Gradle project dir when invoked
    # outside the standard AGP layout.
    set(LLAMA_SRC "${CMAKE_CURRENT_LIST_DIR}/../../../../../third_party/llama.cpp")
endif()
if(NOT EXISTS "${LLAMA_SRC}/CMakeLists.txt")
    message(FATAL_ERROR "llama.cpp not found at ${LLAMA_SRC}. Run scripts/prepare-native.sh")
endif()

add_subdirectory("${LLAMA_SRC}" build-llama EXCLUDE_FROM_ALL)

add_library(stealth_llama_jni SHARED llama_jni.cpp)

target_include_directories(stealth_llama_jni PRIVATE
    "${LLAMA_SRC}"
    "${LLAMA_SRC}/common"
    "${LLAMA_SRC}/include"
    "${LLAMA_SRC}/ggml/include"
    "${LLAMA_SRC}/ggml/src")

target_link_libraries(stealth_llama_jni PRIVATE
    llama
    llama-common
    android
    log)

target_link_options(stealth_llama_jni PRIVATE
    -Wl,--gc-sections
    -Wl,--exclude-libs,ALL
    "-Wl,--version-script=${CMAKE_CURRENT_SOURCE_DIR}/exports.map"
    -Wl,-z,max-page-size=16384
    -Wl,-z,common-page-size=16384)

set_target_properties(stealth_llama_jni PROPERTIES LIBRARY_OUTPUT_DIRECTORY "${CMAKE_BINARY_DIR}/jni")
