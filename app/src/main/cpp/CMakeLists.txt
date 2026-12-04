cmake_minimum_required(VERSION 3.22.1)
project(heifthumb C)

add_library(heifthumb SHARED heifthumb.c)

find_library(log-lib log)
find_library(android-lib android)
find_library(jnigraphics-lib jnigraphics)

target_link_libraries(heifthumb ${log-lib} ${android-lib} ${jnigraphics-lib} dl)
