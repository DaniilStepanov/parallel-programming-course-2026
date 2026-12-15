cmake_minimum_required(VERSION 3.20)
project(lab2 CXX)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_CXX_EXTENSIONS OFF)
set(CMAKE_EXPORT_COMPILE_COMMANDS ON)  # build/compile_commands.json для clangd

if(NOT CMAKE_BUILD_TYPE)
  set(CMAKE_BUILD_TYPE Release)  # -O2 по умолчанию, как в README
endif()

find_package(Threads REQUIRED)

option(TSAN "Собрать с ThreadSanitizer" OFF)
if(TSAN)
  add_compile_options(-fsanitize=thread -g -O1)
  add_link_options(-fsanitize=thread)
endif()

add_executable(lab2 src/main.cpp src/scheduler.cpp)
target_link_libraries(lab2 PRIVATE Threads::Threads)

add_executable(stress extra/stress.cpp)
target_link_libraries(stress PRIVATE Threads::Threads)

add_executable(ministress extra/ministress.cpp)
target_link_libraries(ministress PRIVATE Threads::Threads)
