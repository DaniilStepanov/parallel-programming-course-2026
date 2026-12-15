cmake_minimum_required(VERSION 3.20)
project(lab1 CXX)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_CXX_EXTENSIONS OFF)
set(CMAKE_EXPORT_COMPILE_COMMANDS ON)

if(NOT CMAKE_BUILD_TYPE)
  set(CMAKE_BUILD_TYPE Release)
endif()

find_package(Threads REQUIRED)
find_package(range-v3 CONFIG REQUIRED)
find_package(absl CONFIG REQUIRED)

option(TSAN "ThreadSanitizer Build" OFF)
if(TSAN)
  add_compile_options(-fsanitize=thread -g -O1)
  add_link_options(-fsanitize=thread)
endif()

function(configure_benchmark target)
  target_compile_options(${target} PRIVATE -O2)
  target_include_directories(${target} PRIVATE ${CMAKE_CURRENT_SOURCE_DIR}/src)
  target_link_libraries(${target}
    PRIVATE
      Threads::Threads
      range-v3::range-v3
      absl::random_distributions
  )
endfunction()

add_executable(bench_baseline
  benchmarks/BaselineMain.cpp
  src/SingleThreadCollector.cpp
)
configure_benchmark(bench_baseline)

add_executable(bench_empty_mutex
  benchmarks/EmptyMutexMain.cpp
  src/EmptyCollector.cpp
)
configure_benchmark(bench_empty_mutex)

add_executable(bench_mutex
  benchmarks/MutexMain.cpp
  src/MutexCollector.cpp
)
configure_benchmark(bench_mutex)

add_executable(bench_sharding
  benchmarks/ShardingMain.cpp
  src/ShardingCollector.cpp
)
configure_benchmark(bench_sharding)

add_executable(bench_thread_local
  benchmarks/ThreaLocalMain.cpp
  src/ThreadLocalCollector.cpp
)
configure_benchmark(bench_thread_local)

add_executable(bench_double_buffering
  benchmarks/DoubleBufferingMain.cpp
  src/DoubleBufferingCollector.cpp
)
configure_benchmark(bench_double_buffering)

add_executable(test_sharding_consistency
  tests/ShardingConsistencyMain.cpp
  src/ShardingCollector.cpp
)
configure_benchmark(test_sharding_consistency)
target_include_directories(test_sharding_consistency PRIVATE ${CMAKE_CURRENT_SOURCE_DIR}/tests)

add_executable(test_thread_local_consistency
  tests/ThreadLocalConsistencyMain.cpp
  src/ThreadLocalCollector.cpp
)
configure_benchmark(test_thread_local_consistency)
target_include_directories(test_thread_local_consistency PRIVATE ${CMAKE_CURRENT_SOURCE_DIR}/tests)

add_executable(test_double_buffering_consistency
  tests/DoubleBufferingConsistencyMain.cpp
  src/DoubleBufferingCollector.cpp
)
configure_benchmark(test_double_buffering_consistency)
target_include_directories(test_double_buffering_consistency PRIVATE ${CMAKE_CURRENT_SOURCE_DIR}/tests)

add_executable(test_double_buffering_without_recheck
  tests/DoubleBufferingConsistencyMain.cpp
  src/DoubleBufferingCollector.cpp
)
configure_benchmark(test_double_buffering_without_recheck)
target_include_directories(test_double_buffering_without_recheck PRIVATE ${CMAKE_CURRENT_SOURCE_DIR}/tests)
target_compile_definitions(test_double_buffering_without_recheck PRIVATE DISABLE_ACTIVE_RECHECK)
