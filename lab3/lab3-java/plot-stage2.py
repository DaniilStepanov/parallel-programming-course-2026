import csv
import sys
from collections import defaultdict
from pathlib import Path

import matplotlib

matplotlib.use("Agg")
import matplotlib.pyplot as plt


def label(key):
    mode, pool = key
    return f"Пул из {pool} потоков" if mode == "pool" else "Виртуальные потоки"


def chart(directory, groups, metric, ylabel, limit, name):
    fig, ax = plt.subplots(figsize=(8, 4.5))
    ax.axhline(limit, color="0.5", linestyle="--", label=f"Порог {limit}")
    for key, rows in groups.items():
        rates = [float(row["rate"]) for row in rows]
        values = [float(row[metric]) for row in rows]
        line, = ax.plot(rates, values, marker="o", label=label(key))
        for rate, value, row in zip(rates, values, rows):
            if row["result"] == "fails":
                ax.scatter(rate, value, marker="x", color=line.get_color(), s=115, zorder=5)
    ax.set(xlabel="Поисков в секунду", ylabel=ylabel)
    ax.grid(alpha=0.25)
    ax.legend()
    fig.savefig(directory / name, dpi=160, bbox_inches="tight")
    plt.close(fig)


def describe_failure(row):
    reasons = []
    if float(row["answered_pct"]) < 98:
        reasons.append(f"answered {row['answered_pct']}% при пороге 98%")
    if float(row["p99_ms"]) > 300:
        reasons.append(f"p99 {row['p99_ms']} мс при дедлайне 300 мс")
    if float(row["late_pct"]) > 1:
        reasons.append(f"late {row['late_pct']}% при пороге 1%")
    for field in ("wrong", "orphans", "limit"):
        if int(row[field]):
            reasons.append(f"{field} = {row[field]}")
    return ", ".join(reasons)


def main(directory):
    groups = defaultdict(list)
    with (directory / "metrics.csv").open(encoding="utf-8-sig", newline="") as handle:
        for row in csv.DictReader(handle):
            groups[(row["mode"], int(row["pool"]))].append(row)
    if len(groups) != 3 or any(rows[-1]["result"] != "fails" for rows in groups.values()):
        raise ValueError("Every configuration needs a sweep ending at its first fails")

    chart(directory, groups, "p99_ms", "p99, мс", 300, "rate-p99.png")
    chart(directory, groups, "answered_pct", "answered, %", 98, "rate-answered.png")
    configurations = []
    for key, rows in groups.items():
        holds = [row for row in rows if row["result"] == "HOLDS"]
        last_ok = holds[-1]["rate"] if holds else "—"
        failed = rows[-1]
        configurations.append(f"| {label(key)} | {last_ok} | {failed['rate']} | {failed['p99_ms']} | {describe_failure(failed)} |")

    clean = all(int(row[field]) == 0 for rows in groups.values() for row in rows for field in ("wrong", "orphans", "limit"))
    header = (directory / "harness.txt").read_text(encoding="utf-8-sig").splitlines()[0]
    report = [
        "# Этап 2. Живые цены авиакомпаний", "",
        f"`{header}`. Крестик — первый `fails`.", "",
        "| Режим | Последний `HOLDS`, поиск/с | Первый `fails`, поиск/с | p99 при `fails`, мс | Критерий отказа |",
        "|---|---:|---:|---:|---|", *configurations, "",
        "![Задержка p99](rate-p99.png)", "",
        "![Доля ключей с ответом](rate-answered.png)",
    ]
    if all(float(rows[-1]["answered_pct"]) < 98 and float(rows[-1]["p99_ms"]) <= 300 for rows in groups.values()):
        report.extend(["", "Первый `fails` во всех сериях — по доле ответов. p99 остался ниже 300 мс."])
    if clean:
        report.extend(["", "Все прогоны — `wrong = 0`, `orphans = 0`, `LIMIT = 0`."])
    environment = directory / "environment.txt"
    if environment.exists():
        report.extend(["", "[Условия замеров](environment.txt)"])
    report.extend(["", "[Метрики](metrics.csv) · [Журнал стенда](harness.txt)"])
    (directory / "REPORT.md").write_text("\n".join(report) + "\n", encoding="utf-8")


if __name__ == "__main__":
    main(Path(sys.argv[1]))
