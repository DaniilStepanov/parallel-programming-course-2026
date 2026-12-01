#!/usr/bin/env bash
# Собирает src/ и test/ и прогоняет все *Test.java. Запускать из student-java.
set -euo pipefail
cd "$(dirname "$0")"
rm -rf out && mkdir -p out
javac --release 21 -d out $(find src -name '*.java')
javac --release 21 -cp out -d out $(find test -name '*.java')
status=0
for t in test/*Test.java; do
  name=$(basename "$t" .java)
  echo "=== $name ==="
  java -cp out "$name" ../data/schedule.bin || status=1
done
exit $status
