# /// script
# requires-python = ">=3.10"
# dependencies = ["matplotlib>=3.9"]
# ///

import argparse
import csv
import os
import re
import socket
import subprocess
import sys
from contextlib import contextmanager
from datetime import datetime
from pathlib import Path
from queue import Empty, Queue
from statistics import mean, stdev
from tempfile import TemporaryDirectory
from threading import Thread
from time import monotonic
from zipfile import ZipFile

from harness import Broker, Handler, Server

import matplotlib

matplotlib.use("Agg")
import matplotlib.pyplot as plt


ROOT = Path(__file__).resolve().parent
TOOLCHAIN = ROOT / "kotlin.bat"
HARNESS = ROOT / "harness.py"


def run(command):
    result = subprocess.run(
        [str(arg) for arg in command],
        cwd=ROOT,
        capture_output=True,
        encoding="utf-8",
        errors="replace",
    )
    output = result.stdout + "\n" + result.stderr
    if result.returncode:
        raise RuntimeError(f"Command failed ({result.returncode}): {command}\n{output}")
    return output


def prepare_worker(classes):
    # Resolve the module's actual JDK through its normal Toolchain launch.
    output = run([
        sys.executable, "-X", "utf8", HARNESS, "--level", 0,
        "--cmd", TOOLCHAIN, "run", "-m", "student-java",
        "--jvm-args=-XshowSettings:properties",
    ])
    match = re.search(r"^\s*java\.home\s*=\s*(.+)$", output, re.MULTILINE)
    if not match:
        raise RuntimeError(f"Could not determine the project's JDK:\n{output}")
    java = Path(match.group(1).strip()) / "bin" / "java.exe"

    output = run([TOOLCHAIN, "package", "-m", "student-java", "-f", "executable-jar"])
    match = re.search(r"Package created at:\s*(.+?\.jar)\s*$", output, re.MULTILINE)
    if not match:
        raise RuntimeError(f"Could not find the packaged worker:\n{output}")
    jar = Path(match.group(1).strip())
    # Toolchain's executable JAR stores the application and its runtime dependencies as nested JARs.
    libraries = []
    with ZipFile(jar) as bundle:
        for name in bundle.namelist():
            if name.startswith("BOOT-INF/lib/") and name.endswith(".jar"):
                library = classes / Path(name).name
                library.write_bytes(bundle.read(name))
                libraries.append(str(library))
    classpath = os.pathsep.join(libraries)
    source = ROOT / "benchmark-support" / "BenchmarkWorker.java"
    run([java.with_name("javac.exe"), "-cp", classpath, "-d", classes, source])
    return [java, "-cp", os.pathsep.join((str(classes), classpath)), "BenchmarkWorker"]


def wait_for_message(messages, prefix, timeout=120):
    deadline = monotonic() + timeout
    output = []
    while True:
        try:
            line = messages.get(timeout=max(0, deadline - monotonic()))
        except Empty:
            raise RuntimeError(f"Worker timed out waiting for {prefix}:\n" + "\n".join(output)) from None
        if line is None:
            raise RuntimeError(f"Worker exited before {prefix}:\n" + "\n".join(output))
        if line.startswith(prefix):
            return line
        output.append(line)


@contextmanager
def warm_jvm(command):
    process = subprocess.Popen(
        [str(arg) for arg in command], cwd=ROOT, stdin=subprocess.PIPE,
        stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True,
        encoding="utf-8", errors="replace", bufsize=1,
    )
    messages = Queue()

    def read_output():
        for line in process.stdout:
            messages.put(line.rstrip())
        messages.put(None)

    reader = Thread(target=read_output, daemon=True)
    reader.start()
    try:
        wait_for_message(messages, "READY")
        yield process, messages
    finally:
        try:
            process.stdin.close()
            process.wait(timeout=5)
        except (BrokenPipeError, subprocess.TimeoutExpired):
            process.kill()
            process.wait()
        reader.join()
        process.stdout.close()


def run_trial(worker, level, partitions, seed, repeat, warmup):
    process, messages = worker
    broker = Broker(level, seed, partitions)
    with Server(("127.0.0.1", 0), Handler) as server:
        server.broker = broker
        thread = Thread(target=server.serve_forever, args=(0.05,), daemon=True)
        thread.start()
        try:
            # The broker has generated the dataset and is serving requests before timing starts.
            with socket.create_connection(server.server_address, timeout=5) as connection:
                connection.sendall(b"PING\n")
                with connection.makefile("rb") as response:
                    if response.readline() != b"PONG\n":
                        raise RuntimeError("Broker did not respond to readiness check")

            host, port = server.server_address
            process.stdin.write(f"{host} {port} {partitions} {partitions} {level}\n")
            process.stdin.flush()
            elapsed = int(wait_for_message(messages, "DONE ").split()[1]) / 1e9
        finally:
            server.shutdown()
            thread.join()

    error = broker.check()
    if error:
        raise RuntimeError(f"Level {level}, P={partitions}: {error}")

    row = {
        "level": level,
        "partitions": partitions,
        "map_workers": partitions,
        "seed": seed,
        "repeat": repeat,
        "seconds": elapsed,
        "paid": sum(broker.paid.values()),
        "shuffle": sum(map(len, broker.logs)),
        "dlq": sum(broker.dlq.values()),
        "unique_dlq": len(broker.dlq),
        "redeliveries": sum(n - 1 for n in broker.attempts.values()),
        "revenue": ", ".join(f"{c}={v}" for c, v in sorted(broker.results.items())),
    }
    phase = "warmup" if warmup else "run"
    print(f"Level {level}, P={partitions}, {phase} {repeat}: {elapsed:.3f} s, shuffle={row['shuffle']}", flush=True)
    return row


def benchmark_configuration(command, level, partitions, seed, warmups, repeats):
    # A fresh JVM per configuration keeps its warmup workload specific to that configuration.
    with warm_jvm(command) as worker:
        for repeat in range(1, warmups + 1):
            run_trial(worker, level, partitions, seed, repeat, warmup=True)
        rows = [run_trial(worker, level, partitions, seed, repeat, warmup=False)
                for repeat in range(1, repeats + 1)]
    for row in rows:
        row["warmups"] = warmups
    return rows


def samples(rows, level, partitions, metric):
    return [row[metric] for row in rows if row["level"] == level and row["partitions"] == partitions]


def plot_results(rows, partitions, traffic_partitions, output):
    fig, ax = plt.subplots(figsize=(8, 4.8), layout="constrained")
    for level, color in [(1, "#2563eb"), (2, "#ea580c")]:
        times = [samples(rows, level, p, "seconds") for p in partitions]
        ax.errorbar(partitions, [mean(t) for t in times],
                    yerr=[stdev(t) if len(t) > 1 else 0 for t in times],
                    marker="o", capsize=4, color=color, label=f"Level {level}")
    ax.set(title="Масштабируемость MapReduce", xlabel="Число партиций и Map-воркеров (P)", ylabel="Время выполнения, с")
    ax.set_xscale("log", base=2)
    ax.set_xticks(partitions, labels=partitions)
    ax.set_ylim(bottom=0)
    ax.grid(axis="y", alpha=0.25)
    ax.legend()
    fig.savefig(output / "scalability.png", dpi=180)
    plt.close(fig)

    levels = (1, 2, 4)
    counts = [mean(samples(rows, level, traffic_partitions, "shuffle")) for level in levels]
    fig, ax = plt.subplots(figsize=(7, 4.8), layout="constrained")
    bars = ax.bar([f"Level {level}" for level in levels], counts,
                  color=["#2563eb", "#ea580c", "#7c3aed"], width=0.6)
    ax.bar_label(bars, labels=[f"{count:,.0f}".replace(",", " ") for count in counts], padding=4)
    ax.set(title=f"Число записей shuffle (P={traffic_partitions})", ylabel="Записи в журнале shuffle")
    ax.set_ylim(0, max(counts) * 1.15)
    ax.grid(axis="y", alpha=0.25)
    ax.set_axisbelow(True)
    fig.savefig(output / "shuffle.png", dpi=180)
    plt.close(fig)
    return counts


def write_report(rows, partitions, traffic_partitions, counts, output):
    report = [
        "# Результаты экспериментов", "",
        f"Seed: {rows[0]['seed']}. Число Map-воркеров равно P. "
        f"Для каждой конфигурации выполняется {rows[0]['warmups']} прогревочных запусков в той же JVM. "
        "Каждый запуск получает новый подготовленный стенд и датасет. "
        "Замеры охватывают вызов Main.main: запуск воркеров, сетевой обмен и обработку заказов. "
        "Сборка Kotlin, запуск JVM, подготовка стенда и проверка результата выполняются вне замеров.", "",
        "## Масштабируемость", "",
        "![Масштабируемость](scalability.png)", "",
        "Среднее время по повторам. Погрешности на графике — стандартное отклонение.", "",
        "| P | Level 1, с | Level 2, с |", "|---:|---:|---:|",
    ]
    for p in partitions:
        report.append(f"| {p} | {mean(samples(rows, 1, p, 'seconds')):.3f} | {mean(samples(rows, 2, p, 'seconds')):.3f} |")
    first, last = partitions[0], partitions[-1]
    speedups = [mean(samples(rows, level, first, "seconds")) / mean(samples(rows, level, last, "seconds"))
                for level in (1, 2)]
    report += [
        "", f"При увеличении P с {first} до {last} измеренное ускорение составило "
        f"{speedups[0]:.2f}× для Level 1 и {speedups[1]:.2f}× для Level 2.", "",
        "Линейному ускорению мешают последовательная часть работы (закон Амдала), "
        "сетевые запросы, синхронизация внутри брокера и запуск потоков. "
        "В стенде восемь категорий, поэтому при P > 8 дополнительные Reduce-воркеры "
        "не получают вкладов в выручку. Увеличение числа Map-воркеров также повышает конкуренцию за брокер.", "",
        "## Сетевой трафик", "", "![Записи shuffle](shuffle.png)", "",
        f"При P={traffic_partitions} Combiner сокращает число записей в {counts[0] / counts[1]:.2f} раза. "
        f"На Level 4 число записей увеличивается на {counts[2] - counts[1]:.0f} из-за повторной доставки пачек. "
        "Reduce-воркер учитывает каждый устойчивый ключ вклада только один раз, поэтому итоговая выручка совпадает.",
        "", "Исходные измерения: [measurements.csv](measurements.csv).", "",
    ]
    (output / "REPORT.md").write_text("\n".join(report), encoding="utf-8")


def main():
    parser = argparse.ArgumentParser(description="Benchmark Levels 1, 2 and 4 and plot the results.")
    parser.add_argument("--partitions", type=int, nargs="+", default=[1, 2, 4, 8, 16])
    parser.add_argument("--repeats", type=int, default=3)
    parser.add_argument("--warmups", type=int, default=3)
    parser.add_argument("--seed", type=int, default=404)
    parser.add_argument("--output", type=Path, default=ROOT / "benchmark-results" / datetime.now().strftime("%Y%m%d-%H%M%S"))
    args = parser.parse_args()
    if args.repeats < 1 or min(args.partitions) < 1:
        parser.error("partitions and repeats must be positive")
    if args.warmups < 0:
        parser.error("warmups must be nonnegative")

    partitions = sorted(set(args.partitions))
    traffic_partitions = 4 if 4 in partitions else partitions[0]
    rows = []
    with TemporaryDirectory(prefix="lab4-benchmark-") as classes:
        command = prepare_worker(Path(classes))
        for p in partitions:
            for level in (1, 2):
                rows.extend(benchmark_configuration(command, level, p, args.seed, args.warmups, args.repeats))
        rows.extend(benchmark_configuration(command, 4, traffic_partitions, args.seed, args.warmups, args.repeats))

    if len({row["revenue"] for row in rows}) != 1:
        raise RuntimeError("Revenue totals differ between benchmark runs")

    args.output.mkdir(parents=True, exist_ok=True)
    with (args.output / "measurements.csv").open("w", encoding="utf-8", newline="") as file:
        writer = csv.DictWriter(file, fieldnames=rows[0].keys())
        writer.writeheader()
        writer.writerows(rows)
    counts = plot_results(rows, partitions, traffic_partitions, args.output)
    write_report(rows, partitions, traffic_partitions, counts, args.output)
    print(f"Results: {args.output.resolve()}")


if __name__ == "__main__":
    main()
