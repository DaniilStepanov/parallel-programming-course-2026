#!/usr/bin/env bash

set -euo pipefail

project_dir="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
cd "$project_dir"

conan install . \
  --output-folder=build-conan \
  --build=missing \
  -s build_type=Release \
  -s compiler.cppstd=20

cmake --preset conan-release
