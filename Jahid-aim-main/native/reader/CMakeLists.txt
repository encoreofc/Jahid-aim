cmake_minimum_required(VERSION 3.22)
project(jahidaim_reader LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

add_executable(reader reader.cpp)

# Fully static libstdc++ so the single ELF file can be pushed to /data/local/tmp
# (or the app's own files dir) and exec'd under `su` without depending on the
# NDK's shared libc++ being resolvable in that shell's environment.
target_link_options(reader PRIVATE -static-libstdc++)
