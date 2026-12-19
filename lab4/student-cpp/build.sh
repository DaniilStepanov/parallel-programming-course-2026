#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
mkdir -p out
"${CXX:-c++}" -std=c++20 -O2 -Wall -Wextra -pthread src/*.cpp -o out/worker
