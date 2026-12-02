#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
report=../report
mkdir -p "$report"
processors=$(nproc)
threadCounts=""
for ((count = 1; count < processors; count *= 2)); do threadCounts="$threadCounts $count"; done
threadCounts="$threadCounts $processors $((2 * processors))"
heavyQueries=Q1,Q2,Q6,Q11
warmup=3
runs=7

measure() {
  local version=$1 threads=$2 threshold=$3 queries=$4
  ./stage1.sh --version "$version" --threads "$threads" --threshold "$threshold" --only "$queries" \
      --warmup "$warmup" --runs "$runs" 2>/dev/null |
    awk -v version="$version" -v threads="$threads" -v threshold="$threshold" \
      '/^Q/ { sub("ms=", "", $NF); print version "," threads "," threshold "," $1 "," $NF }'
}

: > "$report/stage1-check.txt"
for version in seq threads forkjoin; do
  ./stage1.sh --version "$version" > "$report/stage1-output-$version.txt" 2>/dev/null
  echo "$version: $(./check.sh "$report/stage1-output-$version.txt" | tail -1)" | tee -a "$report/stage1-check.txt"
done

echo "version,threads,threshold,query,ms" > "$report/stage1-speedup.csv"
measure seq 1 1024 "$heavyQueries" >> "$report/stage1-speedup.csv"
for threads in $threadCounts; do
  measure threads "$threads" 1024 "$heavyQueries" >> "$report/stage1-speedup.csv"
  measure forkjoin "$threads" 1024 "$heavyQueries" >> "$report/stage1-speedup.csv"
done

echo "version,threads,threshold,query,ms" > "$report/stage1-threshold.csv"
for threshold in 1 4 16 64 256 1024 4096 16384 65536 262144; do
  measure forkjoin "$processors" "$threshold" Q1,Q6 >> "$report/stage1-threshold.csv"
done

: > "$report/stage1-thread-work.txt"
for version in threads forkjoin; do
  ./stage1.sh --version "$version" --threads "$processors" --only Q1 --warmup "$warmup" --runs 1 --stats 2>&1 >/dev/null |
    grep "routes per thread" | sed "s/^/$version /" >> "$report/stage1-thread-work.txt"
done
echo "processors=$processors, results in $report"
