#!/usr/bin/env bash
# собираем программу первого этапа
set -euo pipefail
cd "$(dirname "$0")"

mkdir -p out
"${CXX:-g++}" -std=c++20 -O2 -Wall -Wextra -pthread \
    src/stage1.cpp src/stage1_common.cpp src/stage1_seq.cpp src/stage1_static.cpp \
    src/stage1_pool.cpp src/schedule.cpp \
    -o out/stage1
