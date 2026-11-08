cmake_minimum_required(VERSION 3.22.1)

project("hwui_ext_runtime")

add_library(
    hwui_ext_runtime
    SHARED
    stealth_native.cpp
)

find_library(
    log-lib
    log
)

target_link_libraries(
    hwui_ext_runtime
    ${log-lib}
)
