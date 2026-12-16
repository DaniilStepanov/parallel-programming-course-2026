import csv
import sys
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
        axis.set_ylim(0, max(ideal) + 1)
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


def read_sweep(name):
    rows = []
    for line in (REPORT / name).read_text().splitlines():
        parts = line.split()
        if len(parts) == 15 and parts[0].isdigit():
            rows.append({"rate": int(parts[0]), "p50": float(parts[2]), "p99": float(parts[3]), "answered": float(parts[7]),
                         "holds": parts[14] == "HOLDS"})
    end = next((i + 1 for i, row in enumerate(rows) if not row["holds"]), len(rows))
    return rows[:end]


SWEEPS = {
    "блокирующая, пул 200": "stage2-blocking-pool200.txt",
    "блокирующая, пул 400": "stage2-blocking-pool400.txt",
    "асинхронная, CompletableFuture": "stage2-async.txt",
}


def plot_sweep_metric(sweeps, metric, ylabel, title, filename, limit=None, extra_metric=None):
    figure, axis = plt.subplots(figsize=(8, 5))
    for label, rows in sweeps.items():
        line, = axis.plot([row["rate"] for row in rows], [row[metric] for row in rows], marker="o", label=label)
        if extra_metric is not None:
            axis.plot([row["rate"] for row in rows], [row[extra_metric] for row in rows], marker=".",
                      linestyle="--", color=line.get_color())
        failed = [row for row in rows if not row["holds"]]
        axis.scatter([row["rate"] for row in failed], [row[metric] for row in failed], marker="x", s=140, linewidths=2.5,
                     color=line.get_color(), zorder=3)
    if limit is not None:
        axis.axhline(limit[0], color="gray", linestyle="--", label=limit[1])
    axis.set_xlabel("поисков в секунду")
    axis.set_ylabel(ylabel)
    axis.set_title(title)
    axis.grid(alpha=0.3)
    axis.legend(loc="upper center", bbox_to_anchor=(0.5, -0.15), ncol=2, fontsize=9)
    figure.tight_layout()
    figure.savefig(REPORT / filename, dpi=120)


def slot_seconds(name):
    text = (REPORT / name).read_text(encoding="utf8")
    return float(re.search(r"slotSecondsPerSearch=([0-9.]+)", text)[1])


def plot_stage2():
    sweeps = {label: read_sweep(name) for label, name in SWEEPS.items()}
    plot_sweep_metric(sweeps, "p99", "задержка ответа, мс",
                      "Частота поисков и p99 (сплошная), p50 (пунктир); крестик: fails", "stage2-p99.png",
                      (300, "дедлайн 300 мс"), "p50")
    plot_sweep_metric(sweeps, "answered", "answered, %", "Частота поисков и answered% (крестик: fails)",
                      "stage2-answered.png", (98, "порог HOLDS 98 %"))
    pools = {label: rows for label, rows in sweeps.items() if "пул" in label}
    figure, axis = plt.subplots(figsize=(8, 5))
    for (label, rows), pool in zip(pools.items(), (200, 400)):
        line, = axis.plot([row["rate"] for row in rows], [row["answered"] for row in rows], marker="o", label=label)
        failed = [row for row in rows if not row["holds"]]
        axis.scatter([row["rate"] for row in failed], [row["answered"] for row in failed], marker="x", s=140, linewidths=2.5,
                     color=line.get_color(), zorder=3)
        predicted = pool / slot_seconds(SWEEPS[label])
        axis.axvline(predicted, color=line.get_color(), linestyle=":", label=f"по Литтлу для пула {pool}: {predicted:.0f}/с")
    axis.axhline(98, color="gray", linestyle="--", label="порог HOLDS 98 %")
    axis.set_xlabel("поисков в секунду")
    axis.set_ylabel("answered, %")
    axis.set_title("Блокирующая версия: пул 200 и пул 400")
    axis.grid(alpha=0.3)
    axis.legend(loc="upper center", bbox_to_anchor=(0.5, -0.15), ncol=2, fontsize=9)
    figure.tight_layout()
    figure.savefig(REPORT / "stage2-pool.png", dpi=120)


if __name__ == "__main__":
    if len(sys.argv) == 2:
        REPORT = Path(sys.argv[1])
        plot_stage2()
    else:
        plot_speedup()
        plot_threshold()
        plot_thread_work()
        REPORT = REPORT / "repeat"
        plot_stage2()
