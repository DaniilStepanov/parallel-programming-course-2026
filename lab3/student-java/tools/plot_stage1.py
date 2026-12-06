#!/usr/bin/env python3
"""Benchmarking driver + plotting for lab3 stage1.

Runs the Java solver (lab3.stage1.Main) a number of times with varying --threads and --threshold, collects the
CSV rows that Main emits in measurement mode (--warmup/--runs) and produces the graphs:

  1. speedup vs thread count for each requested query (one PNG per query), one curve per parallel solver
     (--solvers, e.g. forkjoin and stream) against the sequential baseline;
  2. query time vs split threshold (log-x) per requested heavy query at a fixed thread count. Threshold is a
     forkjoin concept only (the StreamSolver has no threshold / granularity knob), so this sweep runs forkjoin;
  3. per-thread work bars for the fastest measured forkjoin configuration. Only forkjoin reports per-worker
     work; the StreamSolver reports a single lane (it does not distribute slices across workers), so the work
     chart is forkjoin-only.

Nothing here is hard-coded to the data. The logical CPU count P is read from the OS (nproc/os.cpu_count()).
"""
import argparse
import csv
import io
import math
import os
import statistics
import subprocess
import sys

import matplotlib

matplotlib.use("Agg")
import matplotlib.pyplot as plt  # noqa: E402


def logical_cpus():
    """Logical CPU count available to the program (P), like `nproc` on Linux."""
    try:
        n = int(subprocess.check_output(["nproc"]).decode().strip())
        if n > 0:
            return n
    except Exception:
        pass
    return os.cpu_count() or 1


def thread_list(p):
    """1..powers of two below P, then P and 2P, unique and sorted."""
    values = [1]
    t = 2
    while t < p:
        values.append(t)
        t *= 2
    values.append(p)
    values.append(2 * p)
    seen = set()
    out = []
    for x in sorted(set(values)):
        if x not in seen and x >= 1:
            seen.add(x)
            out.append(x)
    return out


def run_java(args, solver, threads, threshold, runs):
    cmd = []
    if args.java:
        cmd += args.java.split()
    else:
        cmd += ["java"]
    if args.enable_assertions:
        cmd.append("-ea")
    cmd += ["-cp", args.classpath, "lab3.stage1.Main",
            "--schedule", args.schedule,
            "--queries", args.queries,
            "--solver", solver,
            "--threads", str(threads),
            "--threshold", str(threshold),
            "--warmup", str(args.warmup),
            "--runs", str(runs)]
    proc = subprocess.run(cmd, capture_output=True, text=True, check=False)
    if proc.returncode != 0:
        sys.stderr.write("java failed (rc=%d): %s\n%s\n" % (proc.returncode, " ".join(cmd), proc.stderr))
        raise RuntimeError("java invocation failed")
    reader = csv.DictReader(io.StringIO(proc.stdout))
    rows = []
    for r in reader:
        if not r.get("query"):
            continue
        r["query"] = int(r["query"])
        r["run"] = int(r["run"])
        r["ms"] = int(r["ms"])
        r["count"] = int(r["count"])
        rows.append(r)
    return rows


def median_ms(rows):
    return statistics.median(r["ms"] for r in rows)


def parse_thread_work(cell, n_lanes):
    work = [0] * n_lanes
    cell = cell.strip().strip('"')
    for token in cell.split(";"):
        token = token.strip()
        if not token or "=" not in token:
            continue
        idx, _, value = token.partition("=")
        try:
            lane = int(idx)
            if 0 <= lane < n_lanes:
                work[lane] = int(value)
        except ValueError:
            pass
    return work


def query_key(row):
    # query numbers in the file map to Qn (the Nth query).
    return "Q%d (%s→%s)" % (row["query"], row["from"], row["to"])


def plain_int_formatter(value, pos=None):
    """Render a tick value as a plain number (2**k -> 4), not exponent/power form."""
    if value is None:
        return ""
    f = float(value)
    if abs(f - round(f)) < 1e-9:
        return "%d" % round(f)
    return "%g" % f


def plot_speedup(outdir, p, baseline, by_solver, queries_to_plot, solvers):
    for qid in queries_to_plot:
        qn = int(qid[1:])
        base_rows = [r for r in baseline if r["query"] == qn]
        if not base_rows:
            continue
        base = median_ms(base_rows)

        fig, ax = plt.subplots(figsize=(7, 5))
        all_xs = []
        for solver in solvers:
            data = by_solver.get(solver)
            if not data:
                continue
            xs, ys = [], []
            for threads in sorted(data):
                rows = data[threads].get(qn, [])
                if not rows:
                    continue
                xs.append(threads)
                ys.append(base / median_ms(rows))
            ax.plot(xs, ys, "o-", label=solver)
            all_xs += xs
        if not all_xs:
            plt.close(fig)
            continue
        xmax = max(all_xs + [1]) * 1.15
        ideal = [i for i in range(1, int(xmax) + 1)]
        ax.plot(ideal, ideal, "k--", label="ideal (y=x)")
        ax.set_xscale("log", base=2)
        ax.set_yscale("log", base=2)
        ax.set_xticks(sorted(set(all_xs)))
        ax.set_xticklabels([plain_int_formatter(x) for x in sorted(set(all_xs))])
        ax.get_yaxis().set_major_formatter(plt.FuncFormatter(plain_int_formatter))
        ax.set_xlabel("threads")
        ax.set_ylabel("speedup vs sequential")
        ax.set_title("%s speedup vs threads (P=%d)" % (key(qn, baseline), p))
        ax.grid(True, which="both", alpha=0.3)
        ax.legend()
        fig.tight_layout()
        fig.savefig(os.path.join(outdir, "speedup_%s.png" % (qid,)))
        plt.close(fig)


def key(qid, rows):
    for r in (rows or []):
        if r["query"] == qid:
            return "Q%d (%s->%s)" % (qid, r["from"], r["to"])
    return "query %s" % qid


def plot_threshold(outdir, p, threads, by_threshold, queries_to_plot):
    for qid in queries_to_plot:
        qn = int(qid[1:])
        xs, ys = [], []
        for threshold in sorted(by_threshold):
            rows = by_threshold[threshold].get(qn, [])
            if not rows:
                continue
            xs.append(threshold)
            ys.append(median_ms(rows))
        if not xs:
            continue
        fig, ax = plt.subplots(figsize=(7, 5))
        ax.plot(xs, ys, "o-")
        ax.set_xscale("log", base=2)
        ax.set_xticks(xs)
        ax.set_xticklabels([plain_int_formatter(x) for x in xs])
        ax.get_yaxis().set_major_formatter(plt.FuncFormatter(plain_int_formatter))
        ax.set_xlabel("split threshold (estimated work per slice)")
        ax.set_ylabel("query time (ms, median)")
        ax.set_title("%s time vs threshold (threads=%d, P=%d)" % (key(qn, None), threads, p))
        ax.grid(True, which="both", alpha=0.3)
        fig.tight_layout()
        fig.savefig(os.path.join(outdir, "threshold_%s.png" % (qid,)))
        plt.close(fig)


def plot_work(outdir, p, fastest):
    for qid in fastest:
        top = fastest[qid]
        if not top:
            continue
        best = top["best"]
        best_rows = top["rows"]
        median = median_ms(best_rows)
        # Pool worker lanes only (drop the external-caller lane, index == threads).
        n_lanes = best["threads"]
        # Average each lane's enumerated-work over every measured run: work-stealing assigns leaves
        # to threads nondeterministically per run, so a single run's bars look uneven; the mean is stable.
        acc = [0.0] * n_lanes
        for r in best_rows:
            for i, w in enumerate(parse_thread_work(r["thread_work"], n_lanes)):
                acc[i] += w
        fj_work = [w / len(best_rows) for w in acc]

        fig, ax = plt.subplots(figsize=(9, 4.5))
        idx = list(range(len(fj_work)))
        ax.bar(idx, fj_work, color="tab:green")
        ax.set_xticks(idx)
        ax.set_xticklabels(["w%d" % i for i in idx])
        ax.set_title("forkjoin per-thread work, avg over %d runs (threads=%d, thr=%d, %.0f ms)"
                     % (len(best_rows), best["threads"], best["threshold"], median))
        ax.set_ylabel("routes enumerated per thread")
        ax.set_xlabel("worker lane")
        ax.grid(True, axis="y", alpha=0.3)
        fig.suptitle("%s forkjoin per-thread work (P=%d)" % (key(qid, []), p))
        fig.tight_layout()
        fig.savefig(os.path.join(outdir, "work_%s.png" % (qid,)))
        plt.close(fig)


def main():
    ap = argparse.ArgumentParser(description=__doc__,
                                 formatter_class=argparse.ArgumentDefaultsHelpFormatter)
    ap.add_argument("--schedule", required=True, help="path to schedule.bin")
    ap.add_argument("--queries", required=True, help="path to queries.txt")
    ap.add_argument("--classpath", default="out", help="compiled classes directory (out/)")
    ap.add_argument("--java", default="", help="optional java command prefix (e.g. '/path/to/jdk/bin/java')")
    ap.add_argument("--enable-assertions", action="store_true", help="pass -ea to the JVM")
    ap.add_argument("--warmup", type=int, default=2, help="warmup runs per query per configuration")
    ap.add_argument("--runs", type=int, default=5, help="measured runs per query per configuration (median taken)")
    ap.add_argument("--threads-for-sweep", type=int, default=0,
                    help="threads for the threshold sweep (default: P logical CPUs)")
    ap.add_argument("--threshold", type=int, default=4096,
                    help="threshold used for the thread-count (speedup) sweep")
    ap.add_argument("--thresholds", default="1,64,256,1024,4096,16384,65536",
                    help="comma-separated thresholds for the time-vs-threshold sweep")
    ap.add_argument("--plot-queries", default="Q1,Q2,Q6",
                    help="comma-separated query ids (Qn) to plot")
    ap.add_argument("--solvers", default="forkjoin,stream",
                    help="comma-separated parallel solvers compared on the speedup charts (threshold/work stay forkjoin)")
    ap.add_argument("--outdir", default="bench_out/stage1", help="directory for the generated PNGs")
    args = ap.parse_args()

    p = max(1, args.threads_for_sweep if args.threads_for_sweep > 0 else logical_cpus())
    os.makedirs(args.outdir, exist_ok=True)
    threads = thread_list(p)
    thresholds = [int(t) for t in args.thresholds.split(",") if t.strip()]
    queries_to_plot = [q.strip() for q in args.plot_queries.split(",") if q.strip()]
    solvers = [s.strip() for s in args.solvers.split(",") if s.strip()]
    if not solvers:
        solvers = ["forkjoin"]

    print("logical CPUs P=%d; threads=%s; thresholds=%s; solvers=%s" % (p, threads, thresholds, solvers))

    # Sequential baseline (also supplies the per-thread work of the simplest version).
    baseline = run_java(args, "sequential", 1, 4096, args.runs)

    # Speedup sweep: each requested parallel solver across the thread list at a fixed threshold
    # (StreamSolver ignores --threshold, so the fixed value only matters for forkjoin).
    by_solver = {}
    for solver in solvers:
        by_solver[solver] = {}
        for t in threads:
            rows = run_java(args, solver, t, args.threshold, args.runs)
            per = {}
            for r in rows:
                per.setdefault(r["query"], []).append(r)
            by_solver[solver][t] = per

    # Threshold sweep at a fixed thread count (P) — forkjoin only (stream has no granularity knob).
    sweep_threads = max(1, args.threads_for_sweep) if args.threads_for_sweep > 0 else p
    by_threshold = {}
    for threshold in thresholds:
        rows = run_java(args, "forkjoin", sweep_threads, threshold, args.runs)
        per = {}
        for r in rows:
            per.setdefault(r["query"], []).append(r)
        by_threshold[threshold] = per

    # Fastest configuration per plotted query = the forkjoin (threads,threshold) with the lowest median ms.
    best = {}
    for qid in queries_to_plot:
        qn = int(qid[1:])
        candidate = None
        best_ms = None
        fj_thread = by_solver.get("forkjoin", {})
        for t, per in fj_thread.items():
            if qn in per:
                m = median_ms(per[qn])
                if best_ms is None or m < best_ms:
                    best_ms = m
                    candidate = (t, args.threshold, per[qn])
        for threshold, per in by_threshold.items():
            if qn in per:
                m = median_ms(per[qn])
                if best_ms is None or m < best_ms:
                    best_ms = m
                    candidate = (threshold, per[qn])  # threads = sweep_threads
        if candidate:
            if len(candidate) == 3:
                t, threshold, rows = candidate
            else:
                threshold, rows = candidate
                t = sweep_threads
            best[qid] = {"best": {"threads": t, "threshold": threshold}, "rows": rows}

    plot_speedup(args.outdir, p, baseline, by_solver, queries_to_plot, solvers)
    plot_threshold(args.outdir, p, sweep_threads, by_threshold, queries_to_plot)

    plot_work(args.outdir, p, best)

    print("graphs written to %s" % args.outdir)


if __name__ == "__main__":
    main()