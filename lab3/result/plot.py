import ast
import csv
import os
import statistics
import tempfile
from collections import defaultdict
from pathlib import Path

os.environ.setdefault("MPLCONFIGDIR", str(Path(tempfile.gettempdir()) / "stage1-matplotlib"))
os.environ.setdefault("XDG_CACHE_HOME", str(Path(tempfile.gettempdir()) / "stage1-plot-cache"))
import matplotlib
matplotlib.use("Agg")
import matplotlib.pyplot as plt

root = Path(__file__).resolve().parent
source = root / "data"
plots = root / "plots"
plots.mkdir(parents=True, exist_ok=True)
metadata = dict(line.split("=", 1) for line in (source / "metadata.txt").read_text().splitlines())
cpus = int(metadata["cpus"])
threads = ast.literal_eval(metadata["threads"])
thresholds = ast.literal_eval(metadata["thresholds"])
repeats = int(metadata["repeats"])
forkjoin_threshold = int(metadata["forkjoin_threshold"])
queries = ["Q1", "Q2", "Q6", "Q20"]
groups = defaultdict(list)
with (source / "raw.csv").open() as stream:
    for row in csv.DictReader(stream):
        key = (row["phase"], row["strategy"], int(row["threads"]), int(row["threshold"]), row["query"])
        groups[key].append(float(row["ms"]))
stats = {}
for key, values in groups.items():
    if len(values) != repeats:
        raise ValueError(f"Incomplete measurements: {key}")
    stats[key] = dict(median_ms=statistics.median(values), min_ms=min(values), max_ms=max(values))
with (source / "medians.csv").open("w") as stream:
    writer = csv.DictWriter(stream, fieldnames=["phase", "strategy", "threads", "threshold", "query", "runs",
                                               "median_ms", "min_ms", "max_ms", "speedup"])
    writer.writeheader()
    for key, values in sorted(stats.items()):
        phase, strategy, count, threshold, query = key
        baseline = stats["threads", "single", 1, 0, query]["median_ms"]
        writer.writerow(dict(phase=phase, strategy=strategy, threads=count, threshold=threshold, query=query,
                             runs=repeats, **values, speedup=baseline / values["median_ms"] if phase == "threads" else ""))

plt.rcParams.update({"font.size": 11, "axes.unicode_minus": False, "svg.fonttype": "none"})
colors = {"pool": "#2874A6", "forkjoin": "#D35400"}

def save(figure, name):
    (plots / name).parent.mkdir(parents=True, exist_ok=True)
    figure.tight_layout()
    figure.savefig(plots / (name + ".png"), dpi=170)
    figure.savefig(plots / (name + ".svg"), metadata={"Date": None, "Creator": None})
    plt.close(figure)

for query in queries:
    figure, axis = plt.subplots(figsize=(8, 4.8))
    baseline = stats["threads", "single", 1, 0, query]["median_ms"]
    for strategy, threshold, label in [("pool", 0, "Pool"), ("forkjoin", forkjoin_threshold, f"Fork/Join, порог={forkjoin_threshold}")]:
        speedups = [baseline / stats["threads", strategy, count, threshold, query]["median_ms"] for count in threads]
        axis.plot(threads, speedups, "o-", label=label, color=colors[strategy], linewidth=2)
    axis.plot(threads, threads, "--", color="#777777", label="Идеальное y = x")
    axis.set(title=f"{query}: ускорение", xlabel="Число потоков", ylabel="Ускорение относительно Single")
    axis.set_xticks(threads)
    axis.set_ylim(bottom=0)
    axis.grid(alpha=0.25)
    axis.legend()
    save(figure, "speedup/" + query.lower())

figure, axis = plt.subplots(figsize=(8, 4.8))
values = [stats["threshold", "forkjoin", cpus, threshold, "Q1"] for threshold in thresholds]
medians = [value["median_ms"] for value in values]
errors = [[value["median_ms"] - value["min_ms"] for value in values],
          [value["max_ms"] - value["median_ms"] for value in values]]
axis.errorbar(thresholds, medians, yerr=errors, fmt="o-", capsize=4,
              color=colors["forkjoin"], label="Медиана и min-max")
axis.set_xscale("log", base=2)
axis.set_xticks(thresholds, labels=[str(value) for value in thresholds])
axis.set(title=f"Q1: Fork/Join, {cpus} потоков", xlabel="Порог деления", ylabel="Время, мс")
axis.grid(alpha=0.25)
axis.legend()
save(figure, "threshold-q1")

profiles = defaultdict(lambda: defaultdict(lambda: defaultdict(list)))
with (source / "workers.csv").open() as stream:
    for row in csv.DictReader(stream):
        profiles[row["query"]][row["role"]][int(row["iteration"])].append(row)
selected = {}
for query, roles in profiles.items():
    selected[query] = {}
    for role, rounds in roles.items():
        walls = {iteration: float(rows[0]["wall_ms"]) for iteration, rows in rounds.items()}
        median_wall = statistics.median(walls.values())
        iteration = min(walls, key=lambda value: abs(walls[value] - median_wall))
        selected[query][role] = sorted(rounds[iteration], key=lambda row: int(row["worker"].rsplit("-", 1)[1]))
with (source / "workers-selected.csv").open("w") as stream:
    writer = csv.DictWriter(stream, fieldnames=["role", "strategy", "threads", "threshold", "query", "iteration", "wall_ms", "worker", "cpu_ms"])
    writer.writeheader()
    for roles in selected.values():
        for rows in roles.values():
            writer.writerows(rows)
for query, roles in selected.items():
    figure, axes = plt.subplots(1, 2, figsize=(12, 4.8), sharey=True)
    for axis, (role, rows) in zip(axes, roles.items()):
        strategy = rows[0]["strategy"]
        label = "Pool" if strategy == "pool" else f"Fork/Join, порог={rows[0]['threshold']}"
        title = label if role == "comparison" else f"{'Простая' if role == 'simple' else 'Быстрая'}: {label}"
        positions = list(range(1, len(rows) + 1))
        axis.bar(positions, [float(row["cpu_ms"]) for row in rows], color=colors[strategy])
        axis.set(title=f"{title}: {query}", xlabel="Рабочий поток")
        axis.set_xticks(positions)
        axis.grid(axis="y", alpha=0.25)
    axes[0].set_ylabel("Время CPU, мс")
    save(figure, "workers/" + query.lower())
print("Saved plots as PNG and SVG to", plots)
