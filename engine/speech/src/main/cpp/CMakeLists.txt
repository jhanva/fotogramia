# whisper.cpp v1.9.6 (MIT, ADR-0021). El código fuente se descarga en la configuración y se
# verifica por SHA-256; no se copia al repositorio.
cmake_minimum_required(VERSION 3.22)
project(fotogramia_whisper C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

# La transcripción es inusable sin optimizar: también la variante debug se compila en Release.
set(CMAKE_BUILD_TYPE Release CACHE STRING "" FORCE)

set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_SERVER OFF CACHE BOOL "" FORCE)
set(WHISPER_CURL OFF CACHE BOOL "" FORCE)
set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
set(GGML_CCACHE OFF CACHE BOOL "" FORCE)
set(GGML_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(GGML_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)

include(FetchContent)
FetchContent_Declare(
    whisper
    URL https://github.com/ggml-org/whisper.cpp/archive/refs/tags/v1.9.6.tar.gz
    URL_HASH SHA256=7ab15dc88022d2425ad94dcffd8abbf1b6d7018089b4e48d6b40780738e0b445
    DOWNLOAD_EXTRACT_TIMESTAMP TRUE
)
FetchContent_MakeAvailable(whisper)

add_library(fotogramia_whisper SHARED whisper_jni.cpp)
target_link_libraries(fotogramia_whisper PRIVATE whisper android log)
target_compile_options(fotogramia_whisper PRIVATE -fvisibility=hidden -ffunction-sections -fdata-sections)
target_link_options(fotogramia_whisper PRIVATE
    -Wl,--gc-sections
    -Wl,--exclude-libs,ALL
    # Páginas de 16 KB (exigencia de Google Play para Android 15+).
    -Wl,-z,max-page-size=16384
)
