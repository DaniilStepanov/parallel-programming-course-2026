#!/usr/bin/env python3
"""единый запуск run/full/plot для экспериментов первого этапа"""

from __future__ import annotations

import argparse
from contextlib import contextmanager
import csv
from dataclasses import asdict, dataclass, field
from datetime import datetime
import fcntl
import hashlib
import json
import math
import os
from pathlib import Path
import platform
import re
import shutil
import statistics
import subprocess
import sys
from zoneinfo import ZoneInfo


CPP = Path(__file__).resolve().parent
DATA = CPP.parent / "data"
RESULTS = CPP.parent / "results" / "stage1"
HEADER = re.compile(r"Q(\d+) (\S+) (\S+) (\d+) count=(\d+)(?: ms=(\S+))?")
WORKER = re.compile(r"worker_stats Q(\d+) worker=(\d+) first_flights=(\d+) routes=(\d+) work_ms=(\S+)")
TZ = ZoneInfo("Europe/Moscow")


def now():
    return datetime.now(TZ).isoformat(timespec="seconds")


def digest(path):
    value = hashlib.sha256()
    with Path(path).open("rb") as stream:
        for block in iter(lambda: stream.read(1024 * 1024), b""):
            value.update(block)
    return value.hexdigest()


def json_write(path, value):
    path = Path(path)
    path.parent.mkdir(parents=True, exist_ok=True)
    temporary = path.with_name(path.name + ".tmp")
    temporary.write_text(json.dumps(value, ensure_ascii=False, indent=2) + "\n")
    temporary.replace(path)


def csv_write(path, rows, fields=None):
    with Path(path).open("w", newline="") as stream:
        writer = csv.DictWriter(stream, fieldnames=fields or list(rows[0]))
        writer.writeheader()
        writer.writerows(rows)


def thread_grid(cpus):
    values, count = [], 1
    while count < cpus:
        values.append(count)
        count *= 2
    return values + [cpus, 2 * cpus]


def machine():
    model = platform.processor()
    cpuinfo = Path("/proc/cpuinfo")
    if cpuinfo.exists():
        model = next((line.split(":", 1)[1].strip() for line in cpuinfo.read_text().splitlines()
                      if line.startswith("model name")), model)
    governor = Path("/sys/devices/system/cpu/cpu0/cpufreq/scaling_governor")
    return {"cpus": int(subprocess.check_output(["nproc"], text=True)),
            "model": model, "platform": platform.platform(), "host": platform.node(),
            "affinity": sorted(os.sched_getaffinity(0)),
            "governor": governor.read_text().strip() if governor.exists() else None}


def source_files():
    files = set((CPP / "src").glob("stage1*.cpp")) | set((CPP / "src").glob("stage1*.hpp"))
    files.update(CPP / name for name in ("src/schedule.cpp", "src/schedule.hpp",
                                       "tools/stage1_check.cpp", "build-stage1.sh"))
    return {str(path.relative_to(CPP)): digest(path) for path in sorted(files)}


@dataclass
class Answer:
    number: int
    request: tuple
    count: int
    ms: float | None
    routes: list = field(default_factory=list)


@dataclass(frozen=True)
class Config:
    impl: str
    query: int
    threads: int = 1
    chunk: int = 0

    @property
    def key(self):
        return f"{self.impl}:Q{self.query}:t{self.threads}:c{self.chunk}"

    def folder(self, root):
        path = root / self.impl / f"Q{self.query}" / f"t{self.threads}"
        return path / f"chunk-{self.chunk}" if self.impl == "pool" else path


def read_answers(path):
    answers = []
    for raw in Path(path).read_text().splitlines():
        line = " ".join(raw.split())
        if not line:
            continue
        match = HEADER.fullmatch(line)
        if match:
            number, origin, target, day, count, ms = match.groups()
            answers.append(Answer(int(number), (origin, target, int(day)), int(count),
                                  float(ms) if ms is not None else None))
        elif answers and raw[:1].isspace():
            answers[-1].routes.append(line)
        else:
            raise ValueError(f"неверный формат ответа: {path}: {line}")
    return answers


def validate_answers(path, expected):
    actual = read_answers(path)
    if len(actual) != len(expected):
        raise ValueError(f"{path}: ожидалось {len(expected)} ответов, получено {len(actual)}")
    for number, (got, want) in enumerate(zip(actual, expected), 1):
        if (got.number != number or got.request != want.request
                or got.count != want.count or got.routes != want.routes):
            raise ValueError(f"{path}: неверный ответ {number}")
        if got.ms is None or not math.isfinite(got.ms) or got.ms <= 0:
            raise ValueError(f"{path}: неверное время ответа {number}")
    return actual


def worker_rows(path, output_query, threads, expected):
    rows = []
    for line in Path(path).read_text().splitlines():
        match = WORKER.fullmatch(line)
        if match and int(match.group(1)) == output_query:
            _, worker, first, count, ms = match.groups()
            rows.append({"worker": int(worker), "first_flights": int(first),
                         "routes": int(count), "work_ms": float(ms)})
    rows.sort(key=lambda row: row["worker"])
    if (len(rows) != threads or [row["worker"] for row in rows] != list(range(threads))
            or sum(row["routes"] for row in rows) != expected.count
            or any(not math.isfinite(row["work_ms"]) or row["work_ms"] < 0 for row in rows)):
        raise ValueError(f"{path}: неполная или неверная статистика работников")
    return rows


def archive_attempt(folder):
    if not folder.exists():
        return
    attempt = 1
    while folder.with_name(f"{folder.name}.attempt-{attempt:03}").exists():
        attempt += 1
    folder.rename(folder.with_name(f"{folder.name}.attempt-{attempt:03}"))


@contextmanager
def workspace_lock(root):
    root.mkdir(parents=True, exist_ok=True)
    with (root / ".runner.lock").open("a") as lock:
        try:
            fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
        except BlockingIOError:
            raise RuntimeError("другая серия уже выполняется; дождись её завершения")
        yield


class Series:
    def __init__(self, args):
        self.root = args.results_root.resolve() / args.series
        self.path = self.root / "manifest.json"
        if args.command == "plot":
            self.manifest = json.loads(self.path.read_text())
        else:
            environment = machine()
            parameters = {"warmup": args.warmup, "repeats": args.repeats,
                          "queries": [1, 2, 6, args.light], "grain_query": args.grain_query,
                          "chunks": args.chunks, "threads": thread_grid(environment["cpus"])}
            data = args.data_dir.resolve()
            inputs = {name: digest(data / name) for name in
                      ("schedule.bin", "queries.txt", "expected-stage1.txt")}
            sources = source_files()
            if self.path.exists():
                self.manifest = json.loads(self.path.read_text())
                for key, value in (("machine", environment), ("parameters", parameters),
                                   ("inputs", inputs), ("sources", sources)):
                    if self.manifest[key] != value:
                        raise ValueError(f"условия серии изменились ({key}); используй новую --series")
                if digest(self.root / "bin" / "stage1") != self.manifest["binary_sha256"]:
                    raise ValueError("сохранённый бинарник изменился")
            else:
                if self.root.exists():
                    raise ValueError("папка серии уже существует без manifest.json")
                self.root.mkdir(parents=True)
                with (self.root / "build.txt").open("w") as log:
                    subprocess.run([str(CPP / "build-stage1.sh")], stdout=log,
                                   stderr=subprocess.STDOUT, check=True)
                    subprocess.run([os.environ.get("CXX", "g++"), "-O2", "-std=c++20", "-Wall",
                                    str(CPP / "tools" / "stage1_check.cpp"), "-o",
                                    str(CPP / "out" / "stage1_check")],
                                   stdout=log, stderr=subprocess.STDOUT, check=True)
                if source_files() != sources:
                    raise ValueError("исходники изменились во время сборки")
                for subfolder in ("bin", "inputs", "source"):
                    (self.root / subfolder).mkdir()
                for name in ("stage1", "stage1_check"):
                    shutil.copy2(CPP / "out" / name, self.root / "bin" / name)
                for name in ("queries.txt", "expected-stage1.txt"):
                    shutil.copy2(data / name, self.root / "inputs" / name)
                for name in sources:
                    target = self.root / "source" / name
                    target.parent.mkdir(parents=True, exist_ok=True)
                    shutil.copy2(CPP / name, target)
                compiler = os.environ.get("CXX", "g++")
                self.manifest = {
                    "schema": 1, "created_at": now(), "status": "partial",
                    "machine": environment, "parameters": parameters, "inputs": inputs,
                    "sources": sources, "data_dir": str(data),
                    "binary_sha256": digest(self.root / "bin" / "stage1"),
                    "compiler": subprocess.check_output([compiler, "--version"], text=True).splitlines()[0],
                    "fingerprint": "", "cases": {}, "checks": {}, "selected_chunk": None,
                    "timing": "steady_clock; индексы и создание пула до замера; static включает создание и join потоков"}
                identity = {key: self.manifest[key] for key in
                            ("machine", "parameters", "inputs", "sources", "binary_sha256", "compiler")}
                self.manifest["fingerprint"] = hashlib.sha256(
                    json.dumps(identity, sort_keys=True).encode()).hexdigest()
                self.save()
            self.dataset = data
        self.parameters = self.manifest["parameters"]
        self.reference = read_answers(self.root / "inputs" / "expected-stage1.txt")
        self.queries = [line for line in (self.root / "inputs" / "queries.txt").read_text().splitlines()
                        if line.strip()]
        if len(self.queries) != 20 or len(self.reference) != 20:
            raise ValueError("для первого этапа нужен набор из 20 запросов и ответов")
        for number, (line, expected) in enumerate(zip(self.queries, self.reference), 1):
            origin, target, day = line.split()
            if expected.number != number or (origin, target, int(day)) != expected.request:
                raise ValueError("входные запросы отличаются от эталона")

    def save(self):
        json_write(self.path, self.manifest)

    def log(self, text):
        line = f"[{now()}] {text}"
        print(line, flush=True)
        with (self.root / "progress.log").open("a") as stream:
            stream.write(line + "\n")

    def cached(self, folder, kind, config):
        path = folder / "metadata.json"
        if not path.exists():
            return None
        meta = json.loads(path.read_text())
        if meta.get("fingerprint") != self.manifest["fingerprint"] or meta.get("config") != config:
            raise ValueError(f"несовместимые данные в {folder}")
        if meta.get("kind") != kind:
            raise ValueError(f"неверный тип данных в {folder}")
        if meta.get("status") == "complete":
            try:
                for name, checksum in meta["artifacts"].items():
                    if digest(folder / name) != checksum:
                        raise ValueError("контрольная сумма артефакта отличается")
                return meta
            except (OSError, ValueError, KeyError):
                self.log(f"Повреждённые данные будут пересчитаны: {folder}")
        return None

    def start(self, folder, kind, config):
        archive_attempt(folder)
        folder.mkdir(parents=True)
        meta = {"kind": kind, "config": config, "fingerprint": self.manifest["fingerprint"],
                "status": "incomplete", "started_at": now()}
        json_write(folder / "metadata.json", meta)
        return meta

    def complete(self, folder, meta, files):
        meta.update(status="complete", completed_at=now(),
                    artifacts={name: digest(folder / name) for name in files})
        json_write(folder / "metadata.json", meta)

    def launch(self, folder, impl, threads, chunk, request_file, stats=False, warmup=0):
        command = [str(self.root / "bin" / "stage1"), str(self.dataset / "schedule.bin"),
                   str(request_file), "--impl", impl, "--threads", str(threads)]
        if impl == "pool":
            command += ["--chunk", str(chunk)]
        if stats:
            command += ["--stats"]
        json_write(folder / "command.json", command)
        with (folder / "stdout.txt").open("w") as stdout, (folder / "stderr.txt").open("w") as stderr:
            process = subprocess.Popen(command, stdout=subprocess.PIPE, stderr=stderr, text=True)
            try:
                for line in process.stdout:
                    stdout.write(line)
                    match = HEADER.fullmatch(line.strip())
                    if match:
                        number = int(match.group(1))
                        phase = "прогрев" if number <= warmup else ("замер" if warmup else "ответ")
                        lap = number if number <= warmup else number - warmup
                        self.log(f"  {phase} {lap}: {match.group(6)} мс")
                        stdout.flush()
                if process.wait() != 0:
                    raise RuntimeError(f"поиск завершился с ошибкой: {folder / 'stderr.txt'}")
            except BaseException:
                if process.poll() is None:
                    process.terminate()
                process.wait()
                raise
            finally:
                process.stdout.close()

    def timing(self, config):
        folder = config.folder(self.root)
        cached = self.cached(folder, "timing", asdict(config))
        if cached:
            self.read_timing(config)
            self.manifest["cases"][config.key] = asdict(config)
            self.save()
            self.log(f"Сохранено ранее: {config.key}")
            return
        self.log(f"Измеряем {config.key}")
        meta = self.start(folder, "timing", asdict(config))
        total = self.parameters["warmup"] + self.parameters["repeats"]
        request_file = folder / "queries.txt"
        request_file.write_text((self.queries[config.query - 1] + "\n") * total)
        self.launch(folder, config.impl, config.threads, config.chunk, request_file,
                    warmup=self.parameters["warmup"])
        answers = validate_answers(folder / "stdout.txt", [self.reference[config.query - 1]] * total)
        samples = []
        for index, answer in enumerate(answers):
            warm = index < self.parameters["warmup"]
            samples.append({"query": config.query, "phase": "warmup" if warm else "measure",
                            "round": index + 1 if warm else index - self.parameters["warmup"] + 1,
                            "ms": answer.ms, "count": answer.count})
        times = [row["ms"] for row in samples if row["phase"] == "measure"]
        summary = {**asdict(config), "samples": len(times), "median_ms": statistics.median(times),
                   "min_ms": min(times), "max_ms": max(times)}
        csv_write(folder / "samples.csv", samples)
        csv_write(folder / "summary.csv", [summary])
        self.complete(folder, meta, ["queries.txt", "command.json", "stdout.txt", "stderr.txt",
                                    "samples.csv", "summary.csv"])
        self.manifest["cases"][config.key] = asdict(config)
        self.save()
        self.log(f"Готово {config.key}: медиана {summary['median_ms']:.3f} мс")

    def read_timing(self, config):
        folder = config.folder(self.root)
        if not self.cached(folder, "timing", asdict(config)):
            raise ValueError(f"нет полного замера {config.key}")
        total = self.parameters["warmup"] + self.parameters["repeats"]
        answers = validate_answers(folder / "stdout.txt", [self.reference[config.query - 1]] * total)
        with (folder / "summary.csv").open(newline="") as stream:
            summary = next(csv.DictReader(stream))
        median = statistics.median(answer.ms for answer in answers[self.parameters["warmup"]:])
        if (int(summary["samples"]) != self.parameters["repeats"]
                or not math.isclose(float(summary["median_ms"]), median, rel_tol=1e-12)):
            raise ValueError(f"неверная медиана {config.key}")
        return {**asdict(config), "median_ms": median, "min_ms": float(summary["min_ms"]),
                "max_ms": float(summary["max_ms"]), "samples": int(summary["samples"]),
                "path": str(folder.relative_to(self.root))}

    def correctness(self, impl):
        cpus = self.manifest["machine"]["cpus"]
        config = {"impl": impl, "threads": 1 if impl == "seq" else cpus, "chunk": 1 if impl == "pool" else 0}
        folder = self.root / "checks" / impl
        cached = self.cached(folder, "correctness", config)
        if cached:
            validate_answers(folder / "stdout.txt", self.reference)
            self.manifest["checks"][impl] = "20/20"
            return cached
        self.log(f"Проверка корректности {impl}: все {len(self.reference)} запросов")
        meta = self.start(folder, "correctness", config)
        self.launch(folder, impl, config["threads"], config["chunk"],
                    self.root / "inputs" / "queries.txt", stats=impl == "seq")
        validate_answers(folder / "stdout.txt", self.reference)
        checker = [str(self.root / "bin" / "stage1_check"), str(folder / "stdout.txt"),
                   str(self.root / "inputs" / "expected-stage1.txt")]
        with (folder / "checker.txt").open("w") as output:
            subprocess.run(checker, stdout=output, stderr=subprocess.STDOUT, check=True)
            if self.dataset == DATA.resolve():
                subprocess.run([str(CPP / "check.sh"), str(folder / "stdout.txt")],
                               stdout=output, stderr=subprocess.STDOUT, check=True)
        if impl == "seq":
            meta["first_flights"] = {
                str(number): worker_rows(folder / "stderr.txt", number, 1, expected)[0]["first_flights"]
                for number, expected in enumerate(self.reference, 1)}
        self.complete(folder, meta, ["command.json", "stdout.txt", "stderr.txt", "checker.txt"])
        self.manifest["checks"][impl] = "20/20"
        self.save()
        self.log(f"{impl}: {len(self.reference)}/{len(self.reference)}")
        return meta

    def workers(self, config):
        folder = config.folder(self.root) / "workers"
        cached = self.cached(folder, "workers", asdict(config))
        if cached:
            return json.loads((folder / "selection.json").read_text())
        self.log(f"Статистика работников {config.key}")
        meta = self.start(folder, "workers", asdict(config))
        total = self.parameters["warmup"] + self.parameters["repeats"]
        request_file = folder / "queries.txt"
        request_file.write_text((self.queries[config.query - 1] + "\n") * total)
        self.launch(folder, config.impl, config.threads, config.chunk, request_file,
                    stats=True, warmup=self.parameters["warmup"])
        answers = validate_answers(folder / "stdout.txt", [self.reference[config.query - 1]] * total)
        measured = answers[self.parameters["warmup"]:]
        median = statistics.median(answer.ms for answer in measured)
        selected = min(measured, key=lambda answer: (abs(answer.ms - median), answer.number))
        all_rows = [worker_rows(folder / "stderr.txt", answer.number, config.threads,
                                self.reference[config.query - 1]) for answer in answers]
        rows = all_rows[selected.number - 1]
        first_counts = {sum(row["first_flights"] for row in group) for group in all_rows}
        if len(first_counts) != 1:
            raise ValueError("сумма первых рейсов изменилась между повторами")
        csv_write(folder / "workers.csv", rows)
        selection = {**asdict(config), "output_query": selected.number, "query_ms": selected.ms,
                     "median_with_stats_ms": median, "first_flights": next(iter(first_counts)),
                     "route_count": self.reference[config.query - 1].count,
                     "rule": "измеряемый повтор, ближайший к медиане времени со статистикой"}
        json_write(folder / "selection.json", selection)
        self.complete(folder, meta, ["queries.txt", "command.json", "stdout.txt", "stderr.txt",
                                    "workers.csv", "selection.json"])
        return selection

    def required(self):
        p = self.parameters
        chosen = self.manifest["selected_chunk"]
        if chosen not in p["chunks"]:
            raise ValueError("размер чанка ещё не выбран")
        configs = {Config("seq", q) for q in p["queries"]}
        configs.update(Config("pool", p["grain_query"], self.manifest["machine"]["cpus"], k)
                       for k in p["chunks"])
        for impl in ("static", "pool"):
            configs.update(Config(impl, q, t, chosen if impl == "pool" else 0)
                           for q in p["queries"] for t in p["threads"])
        return sorted(configs, key=lambda c: (c.impl, c.query, c.threads, c.chunk))

    def validate_complete(self):
        p = self.parameters
        if p["warmup"] < 1 or p["repeats"] < 5 or len(p["chunks"]) < 5:
            raise ValueError("для отчёта нужны прогрев, минимум 5 повторов и 5 размеров чанка")
        if set(self.manifest["checks"]) != {"seq", "static", "pool"}:
            raise ValueError("не завершены проверки 20/20")
        if p["threads"] != thread_grid(self.manifest["machine"]["cpus"]):
            raise ValueError("неверная обязательная сетка потоков")
        if (len(p["queries"]) != 4 or p["queries"][:3] != [1, 2, 6]
                or p["queries"][3] not in range(11, 21)):
            raise ValueError("неверный набор тяжёлых и лёгкого запросов")
        for impl in ("seq", "static", "pool"):
            config = {"impl": impl, "threads": 1 if impl == "seq" else self.manifest["machine"]["cpus"],
                      "chunk": 1 if impl == "pool" else 0}
            if not self.cached(self.root / "checks" / impl, "correctness", config):
                raise ValueError(f"неполная проверка корректности {impl}")
        records = [self.read_timing(config) for config in self.required()]
        grain = [r for r in records if r["impl"] == "pool" and r["query"] == p["grain_query"]
                 and r["threads"] == self.manifest["machine"]["cpus"]]
        optimal = min(grain, key=lambda r: (r["median_ms"], r["chunk"]))
        if self.manifest["selected_chunk"] != optimal["chunk"]:
            raise ValueError("чанк не соответствует минимальной измеренной медиане")
        parallel = [r for r in records if r["query"] == p["grain_query"] and r["impl"] != "seq"]
        best = min(parallel, key=lambda r: (r["median_ms"], r["threads"], r["chunk"]))
        if self.manifest["worker_comparison"]["fastest"] != {
                name: best[name] for name in ("impl", "query", "threads", "chunk")}:
            raise ValueError("выбранная быстрая конфигурация не соответствует замерам")
        if self.manifest["worker_comparison"]["simple"] != asdict(
                Config("static", p["grain_query"], self.manifest["machine"]["cpus"])):
            raise ValueError("простая версия для сравнения работников должна использовать P потоков")
        for role in ("simple", "fastest"):
            config = Config(**self.manifest["worker_comparison"][role])
            if not self.cached(config.folder(self.root) / "workers", "workers", asdict(config)):
                raise ValueError(f"нет статистики работников {role}")
        return records

    def full(self):
        p = self.parameters
        if p["warmup"] < 1 or p["repeats"] < 5 or len(p["chunks"]) < 5:
            raise ValueError("full требует прогрев, минимум 5 повторов и 5 значений чанка")
        self.manifest["status"] = "running"
        self.save()
        self.log("Проверки корректности")
        checks = {impl: self.correctness(impl) for impl in ("seq", "static", "pool")}
        first_count = checks["seq"]["first_flights"][str(p["grain_query"])]
        if p["chunks"][0] != 1 or math.ceil(first_count / p["chunks"][-1]) > 4:
            raise ValueError("чанки должны охватывать диапазон от 1 рейса до нескольких задач на запрос")
        self.log("Последовательная база")
        for index, query in enumerate(p["queries"], 1):
            self.log(f"Последовательная база: {index}/{len(p['queries'])}")
            self.timing(Config("seq", query))
        self.log("Выбор размера задачи пула при P потоках")
        for index, chunk in enumerate(p["chunks"], 1):
            self.log(f"Чанки: {index}/{len(p['chunks'])}")
            self.timing(Config("pool", p["grain_query"], self.manifest["machine"]["cpus"], chunk))
        chosen = min(p["chunks"], key=lambda k: (
            self.read_timing(Config("pool", p["grain_query"], self.manifest["machine"]["cpus"], k))["median_ms"], k))
        self.manifest["selected_chunk"] = chosen
        self.save()
        self.log(f"Выбран фиксированный chunk={chosen}")
        for impl in ("static", "pool"):
            configs = [Config(impl, query, threads, chosen if impl == "pool" else 0)
                       for query in p["queries"] for threads in p["threads"]]
            for index, config in enumerate(configs, 1):
                self.log(f"{impl}: конфигурация {index}/{len(configs)}")
                self.timing(config)
        records = [self.read_timing(config) for config in self.required()]
        candidates = [record for record in records if record["query"] == p["grain_query"] and record["impl"] != "seq"]
        fastest = min(candidates, key=lambda record: (record["median_ms"], record["threads"], record["chunk"]))
        simple = Config("static", p["grain_query"], self.manifest["machine"]["cpus"])
        best = Config(**{name: fastest[name] for name in ("impl", "query", "threads", "chunk")})
        self.manifest["worker_comparison"] = {"simple": asdict(simple), "fastest": asdict(best)}
        self.save()
        for config in dict.fromkeys((simple, best)):
            self.workers(config)
        self.plot()

    def plot(self):
        records = self.validate_complete()
        csv_write(self.root / "measurements.csv", records)
        from stage1_report import render
        render(self.root, self.manifest, records)
        self.manifest["status"] = "complete"
        self.manifest["completed_at"] = now()
        self.save()
        self.log(f"Серия завершена: {self.root / 'report.md'}")


def positive(text):
    value = int(text)
    if value <= 0:
        raise argparse.ArgumentTypeError("значение должно быть положительным")
    return value


def nonnegative(text):
    value = int(text)
    if value < 0:
        raise argparse.ArgumentTypeError("значение должно быть неотрицательным")
    return value


def chunks(text):
    values = sorted(set(positive(item) for item in text.split(",")))
    return values


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    common = argparse.ArgumentParser(add_help=False)
    common.add_argument("--series", default="run-001")
    common.add_argument("--results-root", type=Path, default=RESULTS)
    measurement = argparse.ArgumentParser(add_help=False, parents=[common])
    measurement.add_argument("--data-dir", type=Path, default=DATA)
    measurement.add_argument("--warmup", type=nonnegative, default=1)
    measurement.add_argument("--repeats", type=positive, default=5)
    measurement.add_argument("--light", type=int, choices=range(11, 21), default=11)
    measurement.add_argument("--grain-query", type=int, choices=(1, 2, 6), default=1)
    measurement.add_argument("--chunks", type=chunks, default=[1, 2, 4, 8, 16, 32])
    commands = parser.add_subparsers(dest="command", required=True)
    run = commands.add_parser("run", parents=[measurement])
    run.add_argument("--impl", choices=("seq", "static", "pool"), required=True)
    run.add_argument("--query", type=int, choices=range(1, 21), required=True)
    run.add_argument("--threads", type=positive, default=1)
    run.add_argument("--chunk", type=positive, default=1)
    commands.add_parser("full", parents=[measurement])
    commands.add_parser("plot", parents=[common])
    args = parser.parse_args()
    if not re.fullmatch(r"[A-Za-z0-9][A-Za-z0-9_.-]*", args.series):
        parser.error("--series ожидает имя папки без разделителей пути")
    if args.command == "run" and args.impl == "seq" and args.threads != 1:
        parser.error("seq использует один поток")
    series = None
    with workspace_lock(args.results_root.resolve()):
        try:
            # проверяем зависимость графиков до начала долгой полной серии
            if args.command in ("full", "plot"):
                import stage1_report
            series = Series(args)
            if args.command == "full":
                series.full()
            elif args.command == "run":
                config = Config(args.impl, args.query, args.threads, args.chunk if args.impl == "pool" else 0)
                series.timing(config)
            else:
                series.plot()
        except BaseException as error:
            if series is not None:
                series.manifest["status"] = "interrupted" if isinstance(error, KeyboardInterrupt) else "failed"
                series.manifest["last_error"] = str(error)
                series.save()
                series.log(f"Серия остановлена: {error}")
            raise


if __name__ == "__main__":
    try:
        main()
    except KeyboardInterrupt:
        print("Остановлено; повтор той же команды продолжит серию", file=sys.stderr)
        sys.exit(130)
    except (OSError, ValueError, RuntimeError, KeyError, ImportError, subprocess.CalledProcessError) as error:
        print(f"Ошибка: {error}", file=sys.stderr)
        sys.exit(1)
