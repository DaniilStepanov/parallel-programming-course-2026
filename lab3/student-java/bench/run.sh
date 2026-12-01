#!/usr/bin/env bash
# Полный прогон замеров этапа 1 + графики. Запуск: bash bench/run.sh
set -euo pipefail
cd "$(dirname "$0")/.."          # в student-java

if [ ! -d out ]; then ./build.sh; fi

COM="../data/schedule.bin"
Q="../data/queries.txt"
QID="Q1,Q2,Q6,Q11"
RUNS=5
WARM=3
THREADS="1,2,4,8,12,24"          # степени 2 < P(=12), затем P и 2P

J="java -cp out lab3.stage1.bench.Bench"

echo "== baseline (последовательная) =="
$J --schedule $COM --queries $Q --impl sequential --out bench/baseline \
   --id $QID --runs $RUNS --warmup $WARM

echo "== parallel1 (ручные потоки) =="
$J --schedule $COM --queries $Q --impl parallel1 --out bench/parallel1-handwork \
   --id $QID --threads $THREADS --runs $RUNS --warmup $WARM

echo "== parallel2 (Fork/Join, порог 1) =="
$J --schedule $COM --queries $Q --impl parallel2 --out bench/parallel2-forkjoin \
   --id $QID --threads $THREADS --threshold 1 --runs $RUNS --warmup $WARM

echo "== развёртка по порогу (Q1 и Q11, 12 потоков) =="
$J --schedule $COM --queries $Q --impl parallel2 --out bench/parallel2-forkjoin \
   --id Q1,Q11 --threads 12 --threshold-sweep --thresholds 1,2,4,8,16,32 --runs $RUNS --warmup $WARM
$J --schedule $COM --queries $Q --impl parallel3 --out bench/parallel3-fine \
   --id Q1,Q11 --threads 12 --threshold-sweep --thresholds 1,100,1000,10000,100000 --runs $RUNS --warmup $WARM

echo "== parallel3 (мелкая гранулярность, порог 1000) =="
$J --schedule $COM --queries $Q --impl parallel3 --out bench/parallel3-fine \
   --id $QID --threads $THREADS --threshold 1000 --runs $RUNS --warmup $WARM

echo "== parallel4 (единая рекурсия, эксперимент; порог 1) =="
$J --schedule $COM --queries $Q --impl parallel4 --out bench/parallel4-single \
   --id Q1,Q11 --threads 12 --threshold 1 --runs $RUNS --warmup $WARM
$J --schedule $COM --queries $Q --impl parallel4 --id Q1,Q11 --threads 1,12 \
   --threshold 1 --out bench/parallel4-single --verify

echo "== фазы parallel3 (сборка пар vs третье плечо) =="
$J --schedule $COM --queries $Q --impl parallel3 --id Q1,Q11 --threads 12 \
   --threshold 1000 --out bench/parallel3-fine --phases

echo "== работа по потокам (Q1 и Q11, 12 потоков; простая и быстрая) =="
$J --schedule $COM --queries $Q --impl parallel1 --threads 12 --id Q1,Q11 \
   --out bench/parallel1-handwork --work
$J --schedule $COM --queries $Q --impl parallel3 --threads 12 --id Q1,Q11 \
   --threshold 1000 --out bench/parallel3-fine --work

echo "== графики =="
python bench/plot.py
echo "Готово. Данные: bench/baseline, bench/parallel1-handwork. Графики: bench/graphs/"
