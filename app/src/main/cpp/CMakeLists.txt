cmake_minimum_required(VERSION 3.22)
project(bridge C)
add_library(bridge SHARED bridge.c)
target_link_libraries(bridge ${CMAKE_CURRENT_SOURCE_DIR}/libtinyasr.a log m dl)
