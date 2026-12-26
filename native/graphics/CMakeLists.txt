cmake_minimum_required(VERSION 3.22.1)
project(zpcl_pojav_graphics LANGUAGES C)

if(NOT ANDROID)
    message(FATAL_ERROR "图形桥需要 Android NDK 工具链")
endif()

set(up "${CMAKE_CURRENT_SOURCE_DIR}/upstream")
set(lock "${CMAKE_CURRENT_SOURCE_DIR}/upstream.lock")
set_property(DIRECTORY APPEND PROPERTY CMAKE_CONFIGURE_DEPENDS "${lock}")
file(STRINGS "${lock}" pins REGEX "^[0-9a-f]+ ")
foreach(pin IN LISTS pins)
    if(NOT pin MATCHES "^([0-9a-f]+) ([0-9a-f]+) ([A-Za-z0-9_./-]+)$")
        message(FATAL_ERROR "图形源锁格式错误: ${pin}")
    endif()
    set(expected "${CMAKE_MATCH_1}")
    set(path "${up}/${CMAKE_MATCH_3}")
    set_property(DIRECTORY APPEND PROPERTY CMAKE_CONFIGURE_DEPENDS "${path}")
    file(SHA256 "${path}" actual)
    if(NOT actual STREQUAL expected)
        message(FATAL_ERROR "图形上游 SHA-256 不匹配: ${path}")
    endif()
endforeach()

find_package(Python3 3.7 REQUIRED COMPONENTS Interpreter)
set(input_inc "${CMAKE_CURRENT_BINARY_DIR}/pojav_input.inc")
add_custom_command(OUTPUT "${input_inc}"
    COMMAND "${Python3_EXECUTABLE}" "${CMAKE_CURRENT_SOURCE_DIR}/extract_input.py" "${input_inc}"
    DEPENDS "${CMAKE_CURRENT_SOURCE_DIR}/extract_input.py" "${up}/input_bridge_v3.c"
    VERBATIM)

# 官方客体 GLFW 的 System.loadLibrary 和 LWJGL 符号查找都要求此名称。
# Java/JLI 启动仍由独立的 libpojavexec_headless.so 负责。
# sdl_bridge.c：Minecraft 26.3 的 SDL3 宿主桥（dummy 视频驱动 + 图形桥接线，bytehook 接管 SDL 入口）。
add_library(pojavexec SHARED port/window.c port/gl_bridge.c port/mesa_bridge.c port/input.c port/sdl_bridge.c port/sdl_input.c "${input_inc}"
    "${up}/ctxbridges/egl_loader.c" "${up}/ctxbridges/loader_dlopen.c")
# 上游 egl_loader.c 用 printf 却未包含 stdio.h；原件不改，编译时补上头文件。
set_source_files_properties("${up}/ctxbridges/egl_loader.c" PROPERTIES COMPILE_OPTIONS "-include;stdio.h")
set_target_properties(pojavexec PROPERTIES C_STANDARD 11 C_STANDARD_REQUIRED YES C_VISIBILITY_PRESET hidden)
target_include_directories(pojavexec PRIVATE "${up}" "${up}/ctxbridges" "${CMAKE_CURRENT_BINARY_DIR}"
    "${CMAKE_CURRENT_SOURCE_DIR}/sdl3/include")
# Lab APKs use Debug. Optimize the per-frame bridge while keeping symbols and frame pointers.
set_property(SOURCE port/window.c port/gl_bridge.c port/mesa_bridge.c port/input.c port/sdl_bridge.c port/sdl_input.c
    APPEND PROPERTY COMPILE_OPTIONS "$<$<CONFIG:Debug>:-O2>" "$<$<CONFIG:Debug>:-fno-omit-frame-pointer>")
target_compile_options(pojavexec PRIVATE -Wall -Wextra -Wno-unused-parameter -Werror=implicit-function-declaration)
target_link_options(pojavexec PRIVATE "LINKER:--no-undefined" "LINKER:-z,max-page-size=16384" "LINKER:-z,common-page-size=16384")
target_link_libraries(pojavexec PRIVATE android EGL GLESv2 m log dl)
find_package(bytehook REQUIRED CONFIG)
target_link_libraries(pojavexec PRIVATE bytehook::bytehook)
