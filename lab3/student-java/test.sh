#!/usr/bin/env bash
set -eu

usage() {
  cat <<'EOF'
Запуск: test.sh [seq|pool|pool-scale|pool-chunks|forkjoin|forkjoin-scale|forkjoin-thresholds|all]
        test.sh seq Qn [outputDirectory [outputFile [warmupPasses]]]
        test.sh pool Qn [threads [chunkSize [warmupPasses [outputFile]]]]
        test.sh forkjoin Qn [parallelism [threshold [warmupPasses [outputFile]]]]
Выбор запроса: Q1–Q20. Короткие формы: seq-q1, pool-q6, forkjoin-q6.

  seq          Последовательная серия с проверкой → lab3/data/seq
  pool         Обе серии для фиксированного пула → lab3/data/parallel/fixed
  pool-scale   Число потоков от 1 до 24, порция 1
  pool-chunks  Размер порции от 1 до 32, 12 потоков
  forkjoin     Обе серии Fork/Join → lab3/data/parallel/forkJoin
  forkjoin-scale       Число потоков от 1 до 24, порог деления 1
  forkjoin-thresholds  Порог деления от 1 до 32, 12 потоков
  all          Последовательная база и серии обоих пулов (по умолчанию)
EOF
}

usage_error() {
  printf '%s\n' "$1" >&2
  usage >&2
  exit 2
}

mode=${1-all}
query=
if [ "$#" -gt 0 ]; then shift; fi
case "$mode" in
  seq-q*|seq-Q*|pool-q*|pool-Q*|forkjoin-q*|forkjoin-Q*)
    query=${mode#*-}
    mode="${mode%%-*}-query"
    ;;
  seq|pool|forkjoin)
    if [ "$#" -gt 0 ]; then
      query=$1
      mode="$mode-query"
      shift
    fi
    ;;
esac

case "$mode" in
  seq-query|pool-query|forkjoin-query)
    case "$query" in q*) query="Q${query#q}" ;; esac
    case "$query" in
      Q[1-9]|Q1[0-9]|Q20) query_number=${query#Q} ;;
      *) usage_error "Номер запроса должен быть от Q1 до Q20: $query" ;;
    esac
    if [ "$mode" = seq-query ]; then max_args=3; else max_args=4; fi
    [ "$#" -le "$max_args" ] || usage_error 'Слишком много аргументов.'
    ;;
  *) [ "$#" -eq 0 ] || usage_error 'Этот режим не принимает дополнительные аргументы.' ;;
esac

case "$mode" in
  seq|pool|pool-scale|pool-chunks|forkjoin|forkjoin-scale|forkjoin-thresholds|seq-query|pool-query|forkjoin-query|all) ;;
  -h|--help|help) usage; exit ;;
  *) usage_error "Неизвестный режим: $mode" ;;
esac

cd "$(dirname "$0")/../.."

javac_version=$(javac -version 2>/dev/null || true)
javac_version=${javac_version#javac }
javac_major=${javac_version%%[!0-9]*}
if [ "${javac_major:-0}" -lt 21 ]; then
  if [ -x /usr/libexec/java_home ] && jdk_path=$(/usr/libexec/java_home -F -v 25 2>/dev/null); then
    export PATH="$jdk_path/bin:$PATH"
  else
    printf '%s\n' 'Нужен JDK 21 или новее. Выбери подходящий JDK и запусти скрипт снова.' >&2
    exit 1
  fi
fi

bash lab3/student-java/build.sh
tag=$(date +%Y-%m-%d-%H-%M-%S)
fixed_runner=lab3.stage1.parallel.fixed.FixedThreadPoolSearchTest
forkjoin_runner=lab3.stage1.parallel.forkJoin.ForkJoinRouteSearchTest

# Пять прогонов последовательной базы, один проход прогрева в каждом
run_seq() {
  local r file_name
  for r in 1 2 3 4 5; do
    file_name="seq-$tag-r$r.txt"
    java -Xmx2g -cp lab3/student-java/out lab3.stage1.sequence.SeqTest \
      --all lab3/data/seq "$file_name" 1
    bash lab3/student-java/check.sh "lab3/data/seq/$file_name"
  done
}

# Пять прогонов для заданного числа потоков и размера задачи
run_parallel_trials() {
  local runner=$1 prefix=$2 threads=$3 size=$4 r
  for r in 1 2 3 4 5; do
    java -Xmx2g -cp lab3/student-java/out "$runner" \
      "$threads" "$size" 1 "$prefix-${threads}t-${size}c-$tag-r$r.txt"
  done
}

run_pool() {
  run_parallel_trials "$fixed_runner" pool "$@"
}

run_forkjoin() {
  run_parallel_trials "$forkjoin_runner" forkjoin "$@"
}

run_scaling() {
  local run_model=$1 threads
  for threads in 1 2 4 8 12 24; do
    "$run_model" "$threads" 1
  done
}

run_sizes() {
  local run_model=$1 size
  shift
  for size in "$@"; do
    "$run_model" 12 "$size"
  done
}

run_parallel_experiments() {
  run_scaling "$1"
  # Конфигурация 12 потоков × 1 уже измерена в предыдущей серии.
  run_sizes "$1" 2 4 8 16 32
}

check_query() (
  query_id=$1
  result_path=$2
  reference=$(mktemp "${TMPDIR:-/tmp}/lab3-query.XXXXXX")
  trap 'rm -f "$reference"' EXIT
  awk -v query="$query_id" '/^Q[0-9]+ / { selected = ($1 == query) } selected' \
    lab3/data/expected-stage1.txt > "$reference"
  if [ ! -s "$reference" ]; then
    printf 'В expected-stage1.txt нет запроса %s.\n' "$query_id" >&2
    exit 1
  fi
  java lab3/student-java/tools/Stage1Check.java "$result_path" "$reference"
)

run_seq_query() {
  local output_dir="${1-lab3/data/seq}" warmup="${3-1}"
  local file_name="${2-seq-q$query_number-$tag.txt}"
  java -Xmx2g -cp lab3/student-java/out lab3.stage1.sequence.SeqTest \
    "$query" "$output_dir" "$file_name" "$warmup"
  check_query "$query" "$output_dir/$file_name"
}

run_parallel_query() {
  local runner=$1 prefix=$2 output_dir=$3
  shift 3
  local threads="${1-12}" size="${2-1}" warmup="${3-1}"
  local file_name="${4-$prefix-q$query_number-${threads}t-${size}c-$tag.txt}"
  java -Xmx2g -cp lab3/student-java/out "$runner" \
    "$threads" "$size" "$warmup" "$file_name" "$query_number"
  check_query "$query" "$output_dir/$file_name"
}

case "$mode" in
  seq) run_seq ;;
  pool) run_parallel_experiments run_pool ;;
  pool-scale) run_scaling run_pool ;;
  pool-chunks) run_sizes run_pool 1 2 4 8 16 32 ;;
  forkjoin) run_parallel_experiments run_forkjoin ;;
  forkjoin-scale) run_scaling run_forkjoin ;;
  forkjoin-thresholds) run_sizes run_forkjoin 1 2 4 8 16 32 ;;
  seq-query) run_seq_query "$@" ;;
  pool-query) run_parallel_query "$fixed_runner" pool lab3/data/parallel/fixed "$@" ;;
  forkjoin-query) run_parallel_query "$forkjoin_runner" forkjoin lab3/data/parallel/forkJoin "$@" ;;
  all) run_seq; run_parallel_experiments run_pool; run_parallel_experiments run_forkjoin ;;
esac
