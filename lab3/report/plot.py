import csv
import re
from collections import defaultdict
from pathlib import Path

import matplotlib

matplotlib.use("Agg")
import matplotlib.pyplot as plt

REPORT = Path(__file__).parent
VERSION_LABELS = {"threads": "потоки, ручное деление", "forkjoin": "Fork/Join по парам рейсов"}


def read_rows(name):
    with open(REPORT / name, newline="") as file:
        return list(csv.DictReader(file))


def plot_speedup():
    rows = read_rows("stage1-speedup.csv")
    sequential = {row["query"]: float(row["ms"]) for row in rows if row["version"] == "seq"}
    queries = list(sequential)
    figure, axes = plt.subplots(2, 2, figsize=(11, 8))
    for axis, query in zip(axes.flat, queries):
        maximum_threads = 1
        for version, label in VERSION_LABELS.items():
            points = sorted((int(row["threads"]), sequential[query] / float(row["ms"]))
                            for row in rows if row["version"] == version and row["query"] == query)
            threads = [thread for thread, _ in points]
            maximum_threads = max(maximum_threads, max(threads))
            axis.plot(threads, [speedup for _, speedup in points], marker="o", label=label)
        ideal = [thread for thread in sorted({int(row["threads"]) for row in rows if row["version"] != "seq"})]
        axis.plot(ideal, ideal, linestyle="--", color="gray", label="идеальное ускорение")
        axis.axvline(8, color="gray", linestyle=":", label="8 физических ядер")
        axis.set_ylim(0, 17)
        axis.set_xscale("log", base=2)
        axis.set_xticks(ideal, [str(thread) for thread in ideal])
        axis.set_title(f"{query}: последовательно {sequential[query]:.0f} мс")
        axis.set_xlabel("потоки")
        axis.set_ylabel("ускорение")
        axis.grid(alpha=0.3)
    axes.flat[0].legend()
    figure.tight_layout()
    figure.savefig(REPORT / "stage1-speedup.png", dpi=120)


def plot_threshold():
    rows = read_rows("stage1-threshold.csv")
    figure, axis = plt.subplots(figsize=(8, 5))
    for query in sorted({row["query"] for row in rows}):
        points = sorted((int(row["threshold"]), float(row["ms"])) for row in rows if row["query"] == query)
        axis.plot([threshold for threshold, _ in points], [ms for _, ms in points], marker="o", label=query)
    axis.set_xscale("log", base=2)
    thresholds = sorted({int(row["threshold"]) for row in rows})
    axis.set_xticks(thresholds, [str(threshold) for threshold in thresholds], rotation=45)
    axis.set_xlabel("порог деления: пар «первый + второй рейс» в одной задаче")
    axis.set_ylabel("время запроса, мс")
    axis.set_title("Fork/Join, время запроса от порога деления")
    axis.set_ylim(bottom=0)
    axis.grid(alpha=0.3)
    axis.legend()
    figure.tight_layout()
    figure.savefig(REPORT / "stage1-threshold.png", dpi=120)


def plot_thread_work():
    lines = (REPORT / "stage1-thread-work.txt").read_text().splitlines()
    figure, axes = plt.subplots(1, 2, figsize=(12, 4.5), sharey=True)
    for axis, line in zip(axes, lines):
        version = line.split()[0]
        routes = [int(value) / 1e6 for value in re.findall(r"\d+", line.split("routes per thread:")[1].split("tasks")[0])]
        axis.bar(range(1, len(routes) + 1), routes)
        axis.axhline(sum(routes) / len(routes), color="gray", linestyle="--", label="среднее")
        axis.set_title(f"{VERSION_LABELS[version]}, Q1")
        axis.set_xlabel("поток")
        axis.set_xticks(range(1, len(routes) + 1))
        axis.legend()
    axes[0].set_ylabel("маршрутов перебрано, млн")
    figure.tight_layout()
    figure.savefig(REPORT / "stage1-thread-work.png", dpi=120)


if __name__ == "__main__":
    plot_speedup()
    plot_threshold()
    plot_thread_work()
