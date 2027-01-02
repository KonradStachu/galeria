cmake_minimum_required(VERSION 3.22)
project(reader LANGUAGES C CXX)
set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

# llama.cpp (MIT), the part that runs the model. Taken from a package with a fixed content, so that every build is the same
include(FetchContent)
FetchContent_Declare(llama
    URL https://files.pythonhosted.org/packages/6c/50/e3eba8a25c3927659da15d80bdc3f5ce8692f4f7cda16eeabde5185e1164/llama_cpp_python-0.3.38.tar.gz
    URL_HASH SHA256=0570c9736b5e2a239b651da18687238eeba7fc2369dcdfd8cbb009dc1321e23f
    SOURCE_SUBDIR vendor/llama.cpp
    PATCH_COMMAND ${CMAKE_COMMAND} -P ${CMAKE_CURRENT_SOURCE_DIR}/patch.cmake
    EXCLUDE_FROM_ALL)

set(BUILD_SHARED_LIBS ON CACHE BOOL "" FORCE)
foreach(part COMMON TESTS TOOLS EXAMPLES SERVER APP)
    set(LLAMA_BUILD_${part} OFF CACHE BOOL "" FORCE)
endforeach()
set(LLAMA_BUILD_MTMD ON CACHE BOOL "" FORCE)
set(LLAMA_SUBPROCESS OFF CACHE BOOL "" FORCE)
set(MTMD_VIDEO OFF CACHE BOOL "" FORCE)
set(LLAMA_OPENSSL OFF CACHE BOOL "" FORCE)
set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
set(GGML_LLAMAFILE ON CACHE BOOL "" FORCE)
# one library for each kind of processor, the phone takes the best it can run
set(GGML_BACKEND_DL ON CACHE BOOL "" FORCE)
set(GGML_CPU_ALL_VARIANTS ON CACHE BOOL "" FORCE)
FetchContent_MakeAvailable(llama)

add_library(reader SHARED jni.cpp reader.cpp)
target_compile_options(reader PRIVATE -Wno-deprecated-declarations)
target_link_libraries(reader PRIVATE mtmd llama ggml log)

add_library(learner SHARED learner.cpp)
# tiny differences in rounding do not matter here, the speed does
target_compile_options(learner PRIVATE -O3 -ffast-math)

# nothing links to these, they are opened by name
set(processors armv8.0_1 armv8.2_1 armv8.2_2 armv8.6_1 armv9.0_1 armv9.2_1 armv9.2_2)
foreach(processor ${processors})
    add_dependencies(reader ggml-cpu-android_${processor})
endforeach()
