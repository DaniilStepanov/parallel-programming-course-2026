#!/usr/bin/env python3
import argparse
import csv
import re
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent
BUILD = ROOT / "build"

TESTS = [
    ("stress2", "Этап 2: Шардированный лок", False),
    ("stress3", "Этап 3: Thread-Local состояние", False),
    ("stress4", "Этап 4: Двойная буферизация", True),
    ("stress4-no-check", "Этап 4 (без шага 3): без проверки active", False),
]
KEY_RE = re.compile(r"^\s*([A-Za-z_]\w*)\s*=\s*(\S+)\s*$")


def build():
    subprocess.run(
        ["cmake", "-S", str(ROOT), "-B", str(BUILD), "-DCMAKE_BUILD_TYPE=Release"],
        check=True,
    )
    subprocess.run(
        ["cmake", "--build", str(BUILD), "--target"]
        + [name for name, _, _ in TESTS]
        + ["-j"],
        check=True,
    )


def run_test(binary: Path) -> dict[str, str]:
    print(f"[запуск] {binary.name}", flush=True)
    proc = subprocess.run(
        [str(binary)], cwd=ROOT, text=True, capture_output=True, timeout=600
    )
    print(proc.stdout, end="")
    if proc.returncode not in (0, 1):
        print(proc.stderr, end="", file=sys.stderr)
        raise SystemExit(f"{binary.name}: код возврата {proc.returncode}")

    values: dict[str, str] = {}
    for line in proc.stdout.splitlines():
        m = KEY_RE.match(line)
        if m:
            values[m.group(1)] = m.group(2)
    return values


def as_int(values: dict[str, str], key: str) -> int:
    try:
        return int(values[key])
    except (KeyError, ValueError):
        raise SystemExit(f"Не удалось прочитать поле {key!r} из вывода теста")


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument(
        "--build", action="store_true", help="пересобрать тесты перед запуском"
    )
    args = parser.parse_args()

    if args.build:
        build()

    rows = []
    failures = []

    for name, label, must_be_clean in TESTS:
        binary = BUILD / name
        if not binary.exists():
            print(f"[пропуск] {name}: нет {binary}", file=sys.stderr)
            continue

        values = run_test(binary)
        snapshots = as_int(values, "snapshots")
        broken = as_int(values, "broken")
        less = as_int(values, "sum_lt_count")
        greater = as_int(values, "sum_gt_count")
        actual = as_int(values, "actual_calls")
        final_count = as_int(values, "final_count")
        diff = as_int(values, "count_diff")
        percent = 100.0 * broken / snapshots if snapshots else 0.0

        rows.append(
            {
                "test": name,
                "label": label,
                "snapshots": snapshots,
                "broken": broken,
                "broken_percent": percent,
                "sum_lt_count": less,
                "sum_gt_count": greater,
                "actual_calls": actual,
                "final_count": final_count,
                "count_diff": diff,
            }
        )

        if must_be_clean and (broken != 0 or diff != 0):
            failures.append(
                f"{label}: broken={broken}, count_diff={diff}, "
                f"actual={actual}, final={final_count}"
            )

    if not rows:
        raise SystemExit("Не найдено ни одного собранного стресс-теста")

    csv_path = ROOT / "stress.csv"
    with csv_path.open("w", newline="", encoding="utf-8") as f:
        writer = csv.DictWriter(f, fieldnames=list(rows[0].keys()))
        writer.writeheader()
        writer.writerows(rows)

    print("\n| Реализация | Доля битых снимков (sum != count) | "
          "Снимок: sum < count | Снимок: sum > count | "
          "Итоговый count − число вызовов (после join) |")
    print("| :--- | :---: | :---: | :---: | :---: |")
    for row in rows:
        print(
            f"| {row['label']} | {row['broken_percent']:.2f}% "
            f"({row['broken']}) | {row['sum_lt_count']} | "
            f"{row['sum_gt_count']} | {row['count_diff']} |"
        )

    print(f"\nCSV: {csv_path}")

    if failures:
        print("\nОШИБКИ:", file=sys.stderr)
        for failure in failures:
            print(f"  {failure}", file=sys.stderr)
        raise SystemExit(1)


if __name__ == "__main__":
    main()
