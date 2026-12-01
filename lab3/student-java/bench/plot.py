#!/usr/bin/env python3
"""Строит графики по данным, собранным lab3.stage1.bench.Bench.

Читает bench/*/runs.csv (сырые прогоны) и bench/*/work_*.csv,
медианы/ускорение считает тут же, кладёт PNG в bench/graphs/.
Запуск: python bench/plot.py
"""
import csv
import statistics
from collections import defaultdict
from pathlib import Path

import matplotlib
matplotlib.use("Agg")  # без окна — просто сохраняем PNG
import matplotlib.pyplot as plt

BASE = Path(__file__).resolve().parent
GRAPHS = BASE / "graphs"
GRAPHS.mkdir(exist_ok=True)


def read_runs():
    """(impl, query, threads) -> список времён в мс."""
    data = defaultdict(list)
    for runs_csv in BASE.glob("*/runs.csv"):
        with runs_csv.open() as f:
            for row in csv.DictReader(f):
                key = (row["impl"], row["query"], int(row["threads"]))
                data[key].append(float(row["ms"]))
    return data


def medians(data):
    return {key: statistics.median(times) for key, times in data.items()}


def annotate_by_height(lines, fmt):
    """Подписи значений: самая верхняя линия — сверху, остальные — снизу (со сдвигом).
    Цвет подписи = цвет линии, так что видно, к какой кривой относится число."""
    xs_all = sorted({x for (xs, ys, _) in lines for x in xs})
    for x in xs_all:
        present = sorted(
            ((y, color) for (xs, ys, color) in lines for xx, y in zip(xs, ys) if xx == x),
            reverse=True)
        for rank, (y, color) in enumerate(present):
            dy = 9 if rank == 0 else -8 - 10 * (rank - 1)
            plt.annotate(fmt.format(y), (x, y), textcoords="offset points", xytext=(0, dy),
                         ha="center", fontsize=7, color=color)


def plot_speedup(med, query, impls):
    base = med.get(("sequential", query, 1))
    if base is None:
        print(f"  нет базы (sequential {query}) — пропускаю speedup")
        return
    plt.figure(figsize=(7.5, 5))
    max_threads = 1
    lines = []
    for impl in impls:
        points = sorted((th, med[(impl, query, th)])
                        for (i, q, th) in med if i == impl and q == query)
        if not points:
            continue
        xs = [p[0] for p in points]
        ys = [base / p[1] for p in points]
        max_threads = max(max_threads, max(xs))
        line, = plt.plot(xs, ys, marker="o", label=impl)
        lines.append((xs, ys, line.get_color()))
    plt.plot([1, max_threads], [1, max_threads], "k--", label="идеал (y=x)")
    plt.axhline(1, color="gray", linestyle=":", label="sequential (база)")

    annotate_by_height(lines, "{:.1f}")

    plt.xticks(sorted({x for (xs, ys, _) in lines for x in xs}))
    plt.xlabel("число потоков")
    plt.ylabel("ускорение, × (относительно последовательной)")
    plt.title(f"Ускорение от числа потоков — {query}")
    plt.grid(True, which="both", alpha=0.3)
    plt.legend()
    plt.savefig(GRAPHS / f"speedup_{query}.png", dpi=120, bbox_inches="tight")
    plt.close()


def plot_time(med, query, impls):
    series = {}
    for impl in impls:
        points = sorted((th, med[(impl, query, th)])
                        for (i, q, th) in med if i == impl and q == query)
        if points:
            series[impl] = points
    if not series:
        return

    all_x = [x for points in series.values() for x, _ in points]
    xmin, xmax = min(all_x), max(all_x)
    thread_values = sorted(set(all_x))

    plt.figure(figsize=(7.5, 5))
    lines = []
    for impl, points in series.items():
        ys = [y for _, y in points]
        if impl == "sequential":
            # последовательная версия не зависит от числа потоков — рисуем как линию-ориентир
            plt.hlines(statistics.median(ys), xmin, xmax,
                       linestyles="--", color="gray", label="sequential (база)")
        else:
            xs = [x for x, _ in points]
            line, = plt.plot(xs, ys, marker="o", label=impl)
            lines.append((xs, ys, line.get_color()))

    annotate_by_height(lines, "{:.0f}")

    plt.xticks(thread_values)
    plt.xlabel("число потоков")
    plt.ylabel("медиана времени, мс")
    plt.title(f"Время от числа потоков — {query}")
    plt.grid(True, alpha=0.3)
    plt.legend()
    plt.savefig(GRAPHS / f"time_{query}.png", dpi=120, bbox_inches="tight")
    plt.close()


def plot_work():
    for work_csv in BASE.glob("*/work_*.csv"):
        with work_csv.open() as f:
            rows = list(csv.DictReader(f))
        if not rows:
            continue
        # сортируем по исходной метке и перенумеровываем потоки 0..n-1 (единообразно)
        pairs = sorted((int(r.get("thread", r.get("chunk"))), int(r["work"])) for r in rows)
        labels = list(range(len(pairs)))
        max_work = max(work for _, work in pairs)
        # единицы подбираем по масштабу: крупные — в миллионах, мелкие (Q11) — в тысячах
        if max_work >= 1_000_000:
            scale, unit, fmt = 1e6, "млн", "%.1f"
        else:
            scale, unit, fmt = 1e3, "тыс.", "%.0f"
        values = [work / scale for _, work in pairs]
        plt.figure(figsize=(9.5, 4.5))
        bars = plt.bar(labels, values)
        plt.bar_label(bars, fmt=fmt, padding=2, fontsize=8)
        plt.xticks(labels)
        plt.xlabel("поток (0 … n−1)")
        plt.ylabel(f"работа, {unit} кандидатов")
        plt.title(f"Работа по потокам — {work_csv.stem} ({work_csv.parent.name})")
        plt.grid(True, axis="y", alpha=0.3)
        plt.savefig(GRAPHS / f"{work_csv.stem}_{work_csv.parent.name}.png",
                    dpi=120, bbox_inches="tight")
        plt.close()


def plot_threshold():
    for csv_path in BASE.glob("*/threshold_*.csv"):
        data = defaultdict(list)
        with csv_path.open() as f:
            for row in csv.DictReader(f):
                data[int(row["threshold"])].append(float(row["ms"]))
        if not data:
            continue
        xs = sorted(data)
        ys = [statistics.median(data[x]) for x in xs]
        plt.figure(figsize=(7.5, 5))
        plt.plot(xs, ys, marker="o")
        for x, y in zip(xs, ys):
            plt.annotate(f"{y:.0f}", (x, y), textcoords="offset points", xytext=(0, 7),
                         ha="center", fontsize=8)
        plt.xscale("log")
        plt.xticks(xs, [str(x) for x in xs])
        plt.xlabel("размер задачи = порог деления (логарифмическая шкала)")
        plt.ylabel("медиана времени, мс")
        plt.title(f"Время от порога — {csv_path.stem} ({csv_path.parent.name})")
        plt.grid(True, which="both", alpha=0.3)
        plt.savefig(GRAPHS / f"{csv_path.stem}_{csv_path.parent.name}.png",
                    dpi=120, bbox_inches="tight")
        plt.close()


def main():
    data = read_runs()
    if not data:
        print("Нет данных: bench/*/runs.csv не найдены")
        return
    med = medians(data)
    queries = sorted({q for (_, q, _) in med})
    impls = sorted({i for (i, _, _) in med})
    parallel_impls = [i for i in impls if i != "sequential"] or impls

    for query in queries:
        plot_speedup(med, query, parallel_impls)
        plot_time(med, query, impls)
        print(f"  графики по {query} готовы")
    plot_work()
    plot_threshold()
    print(f"Всё в {GRAPHS}")


if __name__ == "__main__":
    main()
