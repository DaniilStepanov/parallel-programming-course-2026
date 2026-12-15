cmake_minimum_required(VERSION 3.16)
project(Lab1 LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_EXPORT_COMPILE_COMMANDS ON)

option(ENABLE_TSAN "Build with ThreadSanitizer" OFF)

find_package(Threads REQUIRED)

add_compile_options(-pthread)

# ---- Sanitizer / flags ----
if(ENABLE_TSAN)
    add_compile_options(
        -fsanitize=thread
        -g
        -O1
        -fno-omit-frame-pointer
    )
    add_link_options(
        -fsanitize=thread
    )
else()
    add_compile_options(
        -O2
    )
endif()

add_executable(phase0 phase0.cpp)

add_executable(phase1 phase1.cpp)

add_executable(phase1-idle phase1.cpp)
target_compile_definitions(phase1-idle PUBLIC IDLE)

add_executable(phase2 phase2.cpp)

add_executable(phase3 phase3.cpp)

add_executable(phase4 phase4.cpp)

add_executable(phase4-no-check phase4.cpp)
target_compile_definitions(phase4-no-check PUBLIC SKIP_ACTIVE_RECHECK)

add_executable(stress2 phase2.cpp)
target_compile_definitions(stress2 PRIVATE STRESS_MODE)

add_executable(stress3 phase3.cpp)
target_compile_definitions(stress3 PRIVATE STRESS_MODE)

add_executable(stress4 phase4.cpp)
target_compile_definitions(stress4 PRIVATE STRESS_MODE)

add_executable(stress4-no-check phase4.cpp)
target_compile_definitions(stress4-no-check PRIVATE STRESS_MODE SKIP_ACTIVE_RECHECK)
