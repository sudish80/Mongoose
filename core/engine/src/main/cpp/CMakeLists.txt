cmake_minimum_required(VERSION 3.22.1)
project(ollamobile_engine LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)

# Repo root = 5 levels up from core/engine/src/main/cpp
get_filename_component(REPO_ROOT "${CMAKE_CURRENT_SOURCE_DIR}/../../../../.." ABSOLUTE)
set(LLAMA_CPP_DIR "${REPO_ROOT}/third_party/llama.cpp")

if(NOT EXISTS "${LLAMA_CPP_DIR}/CMakeLists.txt")
    message(FATAL_ERROR "llama.cpp submodule not found at ${LLAMA_CPP_DIR}. Run: git submodule update --init --recursive")
endif()

# llama.cpp is pinned; see docs/ARCHITECTURE_REPORT.md §4.
add_subdirectory(${LLAMA_CPP_DIR} llama.cpp)

add_library(engine_jni SHARED
    engine.cpp
    jni_bridge.cpp
)

target_include_directories(engine_jni PRIVATE
    ${LLAMA_CPP_DIR}/include
    ${LLAMA_CPP_DIR}/ggml/include
)

target_link_libraries(engine_jni PRIVATE llama)

find_library(LOG_LIB log)
if(LOG_LIB)
    target_link_libraries(engine_jni PRIVATE ${LOG_LIB})
endif()

if(DEFINED ANDROID_ABI AND DEFINED ANDROID_NDK)
    # Keep the shared library lean.
    target_compile_options(engine_jni PRIVATE
        -fvisibility=hidden
        -ffunction-sections
        -fdata-sections
    )
    target_link_options(engine_jni PRIVATE -Wl,--gc-sections)
endif()
