#!/usr/bin/env python3
import argparse
import csv
import math
import os
import re
import subprocess
import sys
from datetime import datetime
from pathlib import Path

ROOT = Path(__file__).resolve().parent
BUILD = ROOT / "build"

PHASES = [
    ("phase0", "Этап 0: baseline"),
    ("phase1-idle", "Этап 1: пустой лок"),
    ("phase1", "Этап 1: общий лок"),
    ("phase2", "Этап 2: шардирование"),
    ("phase3", "Этап 3: thread-local"),
    ("phase4", "Этап 4: двойная буферизация"),
]
THREADS = [1, 2, 4, 8, 16]
RE_THREADS = re.compile(r"threads\s*=\s*(\d+)\s+ops\s*=\s*(\S+)")
RE_SINGLE = re.compile(r"^\s*ops\s*=\s*(\S+)")
COLORS = ["#4e79a7", "#f28e2b", "#59a14f", "#e15759", "#b07aa1", "#76b7b2"]


def build():
    subprocess.run(
        ["cmake", "-S", str(ROOT), "-B", str(BUILD), "-DCMAKE_BUILD_TYPE=Release"],
        check=True,
    )
    subprocess.run(["cmake", "--build", str(BUILD), "-j"], check=True)


def run_phase(binary: Path) -> dict[int, float]:
    print(f"[запуск] {binary.name}", flush=True)
    proc = subprocess.run([str(binary)], cwd=ROOT, text=True, capture_output=True)
    if proc.returncode != 0:
        print(proc.stdout, end="")
        print(proc.stderr, end="", file=sys.stderr)
        raise SystemExit(f"{binary.name}: код возврата {proc.returncode}")

    print(proc.stdout, end="")
    data: dict[int, float] = {}
    for line in proc.stdout.splitlines():
        m = RE_THREADS.search(line)
        if m:
            data[int(m.group(1))] = float(m.group(2))
            continue
        m = RE_SINGLE.match(line)
        if m:
            data[1] = float(m.group(1))
    return data


def write_csv(path: Path, results):
    with path.open("w", newline="", encoding="utf-8") as f:
        writer = csv.writer(f)
        writer.writerow(["phase", "label", "threads", "ops_per_sec", "mops_per_sec"])
        for phase, label in PHASES:
            for t in sorted(results.get(phase, {})):
                ops = results[phase][t]
                writer.writerow([phase, label, t, f"{ops:.0f}", f"{ops / 1e6:.3f}"])


def print_markdown(results):
    header = "| Реализация | " + " | ".join(f"{t} потоков" for t in THREADS) + " |"
    sep = "| :--- | " + " | ".join(":---:" for _ in THREADS) + " |"
    print("\n" + header)
    print(sep)
    for phase, label in PHASES:
        if phase not in results:
            continue
        cells = []
        for t in THREADS:
            if t in results[phase]:
                cells.append(f"{results[phase][t] / 1e6:.2f}")
            else:
                cells.append("—")
        print(f"| {label} | " + " | ".join(cells) + " |")


def write_svg(path: Path, results):
    width, height = 1120, 560
    left, right, top, bottom = 85, 360, 45, 65
    plot_w, plot_h = width - left - right, height - top - bottom

    ymax = max((v for d in results.values() for v in d.values()), default=1.0) / 1e6
    ymax = max(math.ceil(ymax * 1.1), 1)

    parts = [
        f'<svg xmlns="http://www.w3.org/2000/svg" width="{width}" height="{height}" '
        f'viewBox="0 0 {width} {height}">',
        '<rect width="100%" height="100%" fill="white"/>',
        '<style>'
        'text{font-family:sans-serif;font-size:13px;fill:#222}'
        '.axis{stroke:#333;stroke-width:1.5}'
        '.grid{stroke:#ddd;stroke-width:1}'
        '</style>',
    ]

    for i in range(6):
        value = ymax * i / 5
        y = top + plot_h * (1 - i / 5)
        parts.append(
            f'<line class="grid" x1="{left}" y1="{y:.1f}" '
            f'x2="{left + plot_w}" y2="{y:.1f}"/>'
        )
        parts.append(
            f'<text x="{left - 10}" y="{y + 4:.1f}" '
            f'text-anchor="end">{value:.0f}</text>'
        )

    parts.append(
        f'<line class="axis" x1="{left}" y1="{top + plot_h}" '
        f'x2="{left + plot_w}" y2="{top + plot_h}"/>'
    )
    parts.append(
        f'<line class="axis" x1="{left}" y1="{top}" '
        f'x2="{left}" y2="{top + plot_h}"/>'
    )

    for i, t in enumerate(THREADS):
        x = left + plot_w * i / (len(THREADS) - 1)
        parts.append(
            f'<line class="axis" x1="{x:.1f}" y1="{top + plot_h}" '
            f'x2="{x:.1f}" y2="{top + plot_h + 6}"/>'
        )
        parts.append(
            f'<text x="{x:.1f}" y="{top + plot_h + 24}" '
            f'text-anchor="middle">{t}</text>'
        )

    parts.append(
        f'<text x="{left + plot_w / 2:.1f}" y="{height - 18}" '
        f'text-anchor="middle">Число потоков (T)</text>'
    )
    parts.append(
        f'<text x="20" y="{top + plot_h / 2:.1f}" text-anchor="middle" '
        f'transform="rotate(-90 20 {top + plot_h / 2:.1f})">Млн оп/сек</text>'
    )

    for idx, (phase, label) in enumerate(PHASES):
        if phase not in results:
            continue
        color = COLORS[idx % len(COLORS)]
        points = []
        for t, ops in sorted(results[phase].items()):
            if t not in THREADS:
                continue
            x = left + plot_w * THREADS.index(t) / (len(THREADS) - 1)
            y = top + plot_h * (1 - (ops / 1e6) / ymax)
            points.append((x, y))

        if len(points) > 1:
            polyline = " ".join(f"{x:.1f},{y:.1f}" for x, y in points)
            parts.append(
                f'<polyline points="{polyline}" fill="none" '
                f'stroke="{color}" stroke-width="2"/>'
            )
        for x, y in points:
            parts.append(
                f'<circle cx="{x:.1f}" cy="{y:.1f}" r="4" fill="{color}"/>'
            )

        legend_y = top + idx * 25
        parts.append(
            f'<line x1="{left + plot_w + 20}" y1="{legend_y}" '
            f'x2="{left + plot_w + 50}" y2="{legend_y}" '
            f'stroke="{color}" stroke-width="2"/>'
        )
        parts.append(
            f'<circle cx="{left + plot_w + 35}" cy="{legend_y}" '
            f'r="4" fill="{color}"/>'
        )
        parts.append(
            f'<text x="{left + plot_w + 58}" y="{legend_y + 4}">{label}</text>'
        )

    parts.append("</svg>")
    path.write_text("\n".join(parts), encoding="utf-8")


def write_stand(path: Path):
    lines = [f"date: {datetime.now().isoformat(timespec='seconds')}"]
    for cmd in (["nproc"], ["lscpu"], ["uname", "-a"]):
        try:
            proc = subprocess.run(cmd, text=True, capture_output=True, check=False)
            lines.append(f"$ {' '.join(cmd)}\n{proc.stdout.strip()}")
        except FileNotFoundError:
            pass
    path.write_text("\n\n".join(lines) + "\n", encoding="utf-8")


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument(
        "--build", action="store_true", help="пересобрать перед замерами"
    )
    args = parser.parse_args()

    if args.build:
        build()

    results = {}
    for phase, _ in PHASES:
        binary = BUILD / phase
        if not binary.exists() or not os.access(binary, os.X_OK):
            print(
                f"[пропуск] {phase}: нет исполняемого файла {binary}",
                file=sys.stderr,
            )
            continue
        results[phase] = run_phase(binary)

    if not results:
        raise SystemExit("Не найдено ни одного собранного бинарника")

    csv_path = ROOT / "results.csv"
    svg_path = ROOT / "results.svg"
    stand_path = ROOT / "stand.txt"

    write_csv(csv_path, results)
    print_markdown(results)
    write_svg(svg_path, results)
    write_stand(stand_path)

    print(f"\nCSV:  {csv_path}")
    print(f"SVG:  {svg_path}")
    print(f"Стенд: {stand_path}")


if __name__ == "__main__":
    main()
