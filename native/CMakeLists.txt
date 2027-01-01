cmake_minimum_required(VERSION 3.22.1)
project(next_embedded_engine LANGUAGES C CXX)
# These are source targets, never libraries imported from another Android launcher APK.
add_subdirectory(pojav)
add_subdirectory(graphics)
add_subdirectory(plugins)
