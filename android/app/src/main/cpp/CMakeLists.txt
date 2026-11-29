cmake_minimum_required(VERSION 3.22)
project(dualstation C CXX)

# SwanStation core (GPL-3.0), patched for stereo. Lives at <repo>/core.
set(DS_CORE_DIR "${CMAKE_CURRENT_SOURCE_DIR}/../../../../../core")
add_subdirectory(${DS_CORE_DIR} ${CMAKE_BINARY_DIR}/core)

# Android only packages lib*.so: give the core a normal lib prefix.
set_target_properties(swanstation_libretro PROPERTIES PREFIX "lib" OUTPUT_NAME "swanstation_libretro")

add_library(dualstation SHARED frontend.cpp compositor.cpp native_crash.cpp)
target_include_directories(dualstation PRIVATE ${DS_CORE_DIR}/dep/libretro-common/include)
target_compile_features(dualstation PRIVATE cxx_std_17)
target_link_libraries(dualstation PRIVATE swanstation_libretro EGL GLESv3 aaudio android log)
