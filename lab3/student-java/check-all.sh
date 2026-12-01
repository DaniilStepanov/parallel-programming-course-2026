#!/usr/bin/env bash
# Прогоняет Stage1 всеми реализациями и сверяет каждую с эталоном (Stage1Check).
# Запускать из student-java: ./check-all.sh [threads]
set -euo pipefail
cd "$(dirname "$0")"
THREADS="${1:-12}"

if [ ! -d out ]; then ./build.sh; fi

run() {   # impl, threads, threshold, output
  echo "== $1 (threads=$2, threshold=$3) -> $4 =="
  java -cp out lab3.stage1.Stage1 ../data/schedule.bin ../data/queries.txt "$4" "$1" "$2" "$3"
  java tools/Stage1Check.java "$4" ../data/expected-stage1.txt
}

run sequential 1         1    my-output.txt
run parallel1  "$THREADS" 1    output-parallel-1.txt
run parallel2  "$THREADS" 1    output-parallel-2.txt
run parallel3  "$THREADS" 1000 output-parallel-3.txt

echo "Все версии сверены с эталоном."
