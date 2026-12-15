cmake_minimum_required(VERSION 3.22.1)
project(xingbian_audio CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

add_library(xingbian_audio SHARED audio_engine.cpp)
target_link_libraries(xingbian_audio log aaudio)
target_compile_options(xingbian_audio PRIVATE -O2)
