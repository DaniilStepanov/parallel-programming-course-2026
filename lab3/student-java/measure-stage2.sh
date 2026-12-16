#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
report=${1:-"../report/run-$(date +%Y%m%d-%H%M%S)"}
mkdir "$report"
port=${PORT:-7700}
javac --release 21 -encoding UTF-8 -d out $(find src -name "*.java") tools/Stage2Check.java
java -cp out lab3.Stage2Check
sweep() {
  local name=$1 version=$2 pool=$3 rates=$4
  java -XX:+UseG1GC -XX:+ForceTimeHighResolution -Xms1g -Xmx2g -cp out lab3.Harness \
    --data ../data --impl lab3.StudentAggregator --port "$port" --connections 8 \
    --seconds 20 --warmup 5 --sweep "$rates" --opt version="$version" \
    --opt pool="$pool" --opt margin=40 --opt stats=1 --opt inflight=512 \
    | tee "$report/stage2-$name.txt"
  java tools/MockStats.java "$port" > "$report/stats-$name.json"
}
sweep blocking-pool200 blocking 200 25,50,75
sweep blocking-pool400 blocking 400 25,75,125,150
sweep async async 0 25,100,150,175,200,350
python ../report/plot.py "$report"
