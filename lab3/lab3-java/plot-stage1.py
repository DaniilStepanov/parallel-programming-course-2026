import csv
import sys
from collections import defaultdict
from pathlib import Path
from statistics import mean, median, pstdev

import matplotlib

matplotlib.use("Agg")
import matplotlib.pyplot as plt


MODES = {"stream": "Parallel Stream", "pool-split": "POOL_SPLIT"}


def load_csv(path):
    with path.open(encoding="utf-8-sig", newline="") as handle:
        return list(csv.DictReader(handle))


def save_graph(fig, directory, name):
    path = directory / f"{name}.png"
    fig.savefig(path, dpi=160, bbox_inches="tight")
    plt.close(fig)
    return f"![{name}]({path.name})"


def main(directory):
    environment = dict(line.split("=", 1) for line in (directory / "environment.txt").read_text(encoding="utf-8-sig").splitlines())
    processors = int(environment["processors"])
    thread_counts = list(map(int, environment["threads"].split(",")))
    queries = list(map(int, environment["queries"].split(",")))
    default_chunk = int(environment["default_chunk"])
    mode_chunks = {"stream": 0, "pool-split": default_chunk}
    grouped = defaultdict(list)
    for row in load_csv(directory / "timings.csv"):
        key = (row["mode"], int(row["threads"]), int(row["chunk"]), int(row["query"]))
        grouped[key].append(int(row["ms"]))
    repeats = int(environment["repeats"])
    if any(len(values) != repeats for values in grouped.values()):
        raise ValueError(f"Each timing needs {repeats} samples")
    timings = {key: median(values) for key, values in grouped.items()}

    report = [
        "# Этап 1. Параллельный поиск маршрутов",
        "",
        f"{environment['cpu']}, {processors} логических CPU, GraalVM JDK 25. "
        f"Потоки — {', '.join(map(str, thread_counts))}. POOL_SPLIT — до {default_chunk} вторых рейсов на блок. "
        f"Медиана {repeats} прогонов после {environment['warmup']} прогревочных. Замеряется поиск без построения индекса и вывода.",
        "",
        "Parallel Stream выбран для автоматического разбиения диапазона первых рейсов. "
        "POOL_SPLIT позволяет делить работу по одному первому рейсу между потоками, когда у него много пересадок.", "",
        f"## Сравнение при {processors} потоках",
        "",
        "| Запрос | Последовательно, мс | Stream, мс | Ускорение | POOL_SPLIT, мс | Ускорение |",
        "|---|---:|---:|---:|---:|---:|",
    ]
    for query in queries:
        baseline = timings["sequential", 1, 0, query]
        stream = timings["stream", processors, 0, query]
        split = timings["pool-split", processors, default_chunk, query]
        report.append(f"| Q{query} | {baseline:g} | {stream:g} | {baseline / stream:.2f}× | "
                      f"{split:g} | {baseline / split:.2f}× |")

    report.extend(["", "## Ускорение от числа потоков"])
    at_p = thread_counts.index(processors)
    for query in queries:
        baseline = timings["sequential", 1, 0, query]
        fig, ax = plt.subplots(figsize=(7, 4))
        ax.plot(thread_counts, thread_counts, "--", color="0.5", label="Идеальное ускорение")
        series = {
            mode: [timings[mode, threads, chunk, query] for threads in thread_counts]
            for mode, chunk in mode_chunks.items()
        }
        for mode, times in series.items():
            speedups = [baseline / ms for ms in times]
            label = f"{MODES[mode]} (K={default_chunk})" if mode == "pool-split" else MODES[mode]
            ax.plot(thread_counts, speedups, marker="o", label=label)
        ax.set(xscale="log", yscale="log", title=f"Q{query}. Ускорение от числа потоков",
               xlabel="Потоки", ylabel="Ускорение относительно последовательной версии")
        ax.set_xticks(thread_counts, labels=thread_counts)
        ax.grid(alpha=0.25)
        ax.legend()
        stream = series["stream"][at_p]
        split = series["pool-split"][at_p]
        description = (
            f"При {processors} потоках POOL_SPLIT сокращает время на {1 - split / stream:.0%}, "
            "раздавая продолжения одного первого рейса нескольким потокам."
            if split < stream else
            f"При {processors} потоках дробление пересадок не ускорило поиск "
            f"(Stream {stream:g} мс, POOL_SPLIT {split:g} мс)."
        )
        split_best = min(series["pool-split"])
        split_best_threads = thread_counts[series["pool-split"].index(split_best)]
        report.extend([
            "", save_graph(fig, directory, f"speedup-q{query}"), "",
            f"{description} Минимум POOL_SPLIT — {split_best:g} мс при {split_best_threads} потоках, "
            f"при {thread_counts[-1]} потоках — {series['pool-split'][-1]:g} мс.",
        ])

    chunks = sorted((chunk, ms) for (mode, threads, chunk, query), ms in timings.items()
                    if mode == "pool-split" and threads == processors and query == 6)
    best_chunk, best_ms = min(chunks, key=lambda pair: pair[1])
    fig, ax = plt.subplots(figsize=(7, 4))
    ax.plot(*zip(*chunks), marker="o", color="tab:orange")
    ax.set(xscale="log", title=f"Q6. Размер блока при {processors} потоках",
           xlabel="Максимум вторых рейсов на блок", ylabel="Медиана, мс")
    ax.set_xticks([chunk for chunk, _ in chunks], labels=[chunk for chunk, _ in chunks])
    ax.grid(alpha=0.25)
    report.extend([
        "", "## Влияние размера блока", "", save_graph(fig, directory, "chunk-size-q6"), "",
        f"Лучший блок для Q6 — **{best_chunk}** ({best_ms:g} мс). "
        f"В сравнении версий используется общий для всех запросов блок {default_chunk} "
        f"({timings['pool-split', processors, default_chunk, 6]:g} мс на Q6).",
        f"Крайние размеры {chunks[0][0]} и {chunks[-1][0]} дали {chunks[0][1]:g} и {chunks[-1][1]:g} мс. "
        "Мелкие блоки увеличивают расходы на выдачу задач, а на верхней границе один первый рейс целиком достаётся одному потоку.",
    ])

    workers = defaultdict(list)
    for row in load_csv(directory / "workers.csv"):
        workers[row["mode"]].append(float(row["busy_ms"]))
    fig, axes = plt.subplots(1, 2, figsize=(11, 4), sharey=True)
    observed = {}
    for ax, (mode, name) in zip(axes, MODES.items()):
        busy = sorted(workers[mode], reverse=True)
        observed[mode] = (len(busy), min(busy), max(busy), pstdev(busy) / mean(busy))
        ax.bar(range(1, len(busy) + 1), busy)
        title = f"{name} (K={default_chunk})" if mode == "pool-split" else name
        ax.set(title=title, xlabel="Поток, по убыванию времени")
        ax.grid(axis="y", alpha=0.25)
    axes[0].set_ylabel("Время обработки, мс")
    fig.suptitle(f"Q6. Загрузка потоков при P = {processors}")
    report.extend([
        "", "## Загрузка потоков", "", save_graph(fig, directory, "worker-load-q6"), "",
        "| Режим | Занятые потоки | Время на поток, мс | Относительный разброс |",
        "|---|---:|---:|---:|",
    ])
    for mode, (count, low, high, variation) in observed.items():
        report.append(f"| {MODES[mode]} | {count} | {low:.0f}–{high:.0f} | {variation:.2%} |")
    balanced = min(observed, key=lambda mode: observed[mode][3])
    fastest = environment["fastest_at_p_q6"]
    report.extend([
        "",
        f"На Q6 наименьший разброс времени между занятыми потоками у {MODES[balanced]}. "
        f"По медиане времени запроса при {processors} потоках быстрее {MODES[fastest]}.",
    ])
    checks = directory / "correctness.txt"
    if checks.read_text(encoding="utf-8-sig").count("20/20 queries match") != 3:
        raise ValueError("Expected successful checks for sequential, stream, and pool-split")
    report.extend(["", "`check.ps1` — **20/20** для `sequential`, `stream` и `pool-split`. [Журнал проверки](correctness.txt)."])
    report.extend(["", "[Исходные замеры](timings.csv) · [Профиль потоков](workers.csv)"])
    (directory / "REPORT.md").write_text("\n".join(report) + "\n", encoding="utf-8")


if __name__ == "__main__":
    main(Path(sys.argv[1]))
