# Параллельное программирование, 2026

Материалы курса: лекции и лабораторные работы. Языки лаб: C++20 или Java 17+ на выбор.

## Лекции

| № | Тема | Файл |
|---|---|---|
| 1 | Введение в параллельное программирование | [lect/lecture-01-intro.pdf](lect/lecture-01-intro.pdf) |
| 2 | Синхронизация | [lect/lecture-02-synchronization.pdf](lect/lecture-02-synchronization.pdf) |
| 3 | Баги конкурентности и инструменты, которые их находят | [lect/lecture-03-concurrency-bugs.pdf](lect/lecture-03-concurrency-bugs.pdf) |
| 4 | Профилирование параллельных программ | [lect/lecture-04-profiling.pdf](lect/lecture-04-profiling.pdf) |
| 5 | Пулы, Fork/Join и async | [lect/lecture-05-pools-async.pdf](lect/lecture-05-pools-async.pdf) |
| 6 | SIMD и GPU: lanes и warps | [lect/lecture-06-simd-gpu.pdf](lect/lecture-06-simd-gpu.pdf) |
| 7 | За пределами одной машины: брокеры, MapReduce и потоки данных | [lect/lecture-07-distributed-brokers.pdf](lect/lecture-07-distributed-brokers.pdf) |

## Лабораторные работы

| № | Тема | Описание |
|---|---|---|
| 1 | Коллектор метрик: от одного лока до двойной буферизации | [lab1/README.md](lab1/README.md) |
| 2 | Свой планировщик и где он слепнет | [lab2/README.md](lab2/README.md) |
| 3 | Агрегатор авиабилетов | [lab3/README.md](lab3/README.md) |
| 4 | Выручка по заказам — MapReduce поверх брокера | [lab4/README.md](lab4/README.md) |

## Структура

```
lect/   лекции (PDF)
lab1/   лабораторная 1: задание, результаты заполняются прямо в README
lab2/   лабораторная 2: задание и заготовки student-java/ и student-cpp/
lab3/   лабораторная 3: задание, данные и заготовки student-java/ и student-cpp/
lab4/   лабораторная 4: задание, стенд harness.py и заготовки student-java/ и student-cpp/
```
