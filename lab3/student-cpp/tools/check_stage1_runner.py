#!/usr/bin/env python3
"""проверяем full, возобновление и запрет неполного отчёта на маленьком расписании"""

import json
from pathlib import Path
import struct
import subprocess
import sys


CPP = Path(__file__).resolve().parents[1]


def main():
    parent = CPP / "out" / "runner-selfcheck"
    number = 1
    while (parent / f"attempt-{number}").exists():
        number += 1
    root = parent / f"attempt-{number}"
    data = root / "data"
    data.mkdir(parents=True)
    schedule = b"FLT1" + struct.pack("<III", 2, 1, 40) + b"AAABBBZZ"
    for flight in range(40):
        schedule += struct.pack("<iiHHHHi", 60 + flight, 120 + flight, 0, 1, 0, flight + 1, 100 + flight)
    (data / "schedule.bin").write_bytes(schedule)
    (data / "queries.txt").write_text("AAA BBB 0\n" * 20)
    lines = []
    for query in range(1, 21):
        lines.append(f"Q{query} AAA BBB 0 count=40")
        lines.extend(f"  {100+flight} 60 {flight}" for flight in range(10))
    (data / "expected-stage1.txt").write_text("\n".join(lines) + "\n")
    results = root / "results"
    runner = [sys.executable, str(CPP / "bench_stage1.py")]

    def invoke(mode, series="test", extra=(), expected=0):
        command = runner + [mode, "--series", series, "--results-root", str(results)]
        if mode != "plot":
            command += ["--data-dir", str(data)]
        command += list(extra)
        with (root / "driver.log").open("a") as log:
            process = subprocess.run(command, stdout=log, stderr=subprocess.STDOUT)
        if process.returncode != expected:
            raise RuntimeError(f"unexpected exit {process.returncode}: {command}; see {root/'driver.log'}")

    invoke("full")
    series = results / "test"
    validation = json.loads((series / "validation.json").read_text())
    expected_cases = 4 + 2 * len(validation["thread_grid"]) * 4 + len(validation["chunk_values"]) - 1
    assert validation["timing_configurations"] == expected_cases
    assert validation["required_graphs"] == 7 and validation["status"] == "complete"
    assert all(value in (2, 3) for value in validation["captions_per_graph"].values())
    graphs = json.loads((series / "plots" / "index.json").read_text())["required_graphs"]
    assert len(graphs) == 7
    for graph in graphs.values():
        for name in graph["files"].values():
            assert (series / name).stat().st_size > 100

    def timestamps():
        manifest = json.loads((series / "manifest.json").read_text())
        result = {}
        for config in manifest["cases"].values():
            folder = series / config["impl"] / f"Q{config['query']}" / f"t{config['threads']}"
            if config["impl"] == "pool":
                folder /= f"chunk-{config['chunk']}"
            path = folder / "stdout.txt"
            result[path] = path.stat().st_mtime_ns
        return result

    before = timestamps()
    invoke("full")
    assert timestamps() == before, "resume repeated completed measurements"
    missing = series / "seq" / "Q11" / "t1" / "summary.csv"
    missing.unlink()
    invoke("full")
    after = timestamps()
    changed = [path for path in before if before[path] != after[path]]
    assert changed == [missing.parent / "stdout.txt"], changed
    assert missing.parent.with_name("t1.attempt-001").exists()
    invoke("run", "partial", ("--impl", "seq", "--query", "11"))
    invoke("plot", "partial", expected=1)
    assert not (results / "partial" / "report.md").exists()
    print(f"runner checks passed: {expected_cases} configurations, resume, recovery, 7 charts, incomplete report rejected")
    print(f"test data only: {root}")


if __name__ == "__main__":
    main()
