#!/usr/bin/env python3
"""Benchmarking driver + plotting for lab3 stage1.

Runs the Java solver (lab3.stage1.Main) a number of times with varying --threads and --threshold, collects the
CSV rows that Main emits in measurement mode (--warmup/--runs) and produces the graphs:

  1. speedup vs thread count for each requested query (one PNG per query), one curve per parallel solver
     (--solvers, e.g. forkjoin and stream) against the sequential baseline;
  2. query time vs split threshold (log-x) per requested heavy query at a fixed thread count. Threshold is a
     forkjoin concept only (the StreamSolver has no threshold / granularity knob), so this sweep runs forkjoin;
  3. per-thread work bars for a single (representative) run of the fastest measured forkjoin configuration
     and of the fastest StreamSolver configuration, drawn side by side per query. Both solvers report
     per-worker work (the lane is the pool worker's getPoolIndex()); leaf->worker assignment is
     nondeterministic because of work stealing, so a single run is illustrative, not an average - and a
     heavy "hub" unit shows up as one tall bar.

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


def representative_run(rows):
    """Pick a single run whose time is closest to the median, as a stable single-run sample."""
    if not rows:
        return None
    med = statistics.median(r["ms"] for r in rows)
    return min(rows, key=lambda r: abs(r["ms"] - med))


def draw_work_hist(ax, run, threads, label, color):
    # A single run: both pool-based solvers assign leaves to workers (getPoolIndex()) via work stealing, so
    # the per-run assignment is nondeterministic and we deliberately do NOT average it out. Lanes 0..threads-1
    # are the pool workers; the extra "external caller" lane (index == threads) is reserved but never actually
    # used (both solvers run under invoke()/join(), so the submitting thread does no leaf work), so it is
    # omitted here to avoid an always-empty last column.
    n_lanes = threads
    work = parse_thread_work(run["thread_work"], n_lanes)
    idx = list(range(len(work)))
    ax.bar(idx, work, color=color)
    ax.set_xticks(idx)
    ax.set_xticklabels(["w%d" % i for i in idx])
    ax.set_xlabel("worker lane (%s, threads=%d)" % (label, threads))
    ax.set_ylabel("routes enumerated per thread (single run)")
    ax.grid(True, axis="y", alpha=0.3)


def plot_work(outdir, p, fj_work, stream_work, baseline):
    # Two histograms side by side (README: "simplest and fastest"): forkjoin (fastest) and stream (simplest
    # parallel version). Both use the same thread count for a given query (forkjoin's fastest), so the lane
    # counts match and the two distributions are directly comparable. Each bar set is a single representative
    # run, not the mean over runs.
    qids = list(dict.fromkeys(list(fj_work) + list(stream_work)))
    for qid in qids:
        qn = int(qid[1:])
        fig, axes = plt.subplots(ncols=2, figsize=(13, 4.5), squeeze=False)
        ax_fj, ax_st = axes[0][0], axes[0][1]
        if qid in fj_work:
            threads, rows = fj_work[qid]
            draw_work_hist(ax_fj, representative_run(rows), threads, "forkjoin", "tab:green")
        else:
            ax_fj.axis("off")
        if qid in stream_work:
            threads, rows = stream_work[qid]
            draw_work_hist(ax_st, representative_run(rows), threads, "stream", "tab:orange")
        else:
            ax_st.axis("off")
        fig.suptitle("%s per-thread work (P=%d)" % (key(qn, baseline), p))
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

    # Fastest forkjoin configuration per plotted query = the (threads,threshold) with the lowest median ms,
    # chosen across both the thread sweep and the threshold sweep. This supplies the "fastest" work histogram.
    fj_work = {}
    for qid in queries_to_plot:
        qn = int(qid[1:])
        best_threads = None
        best_ms = None
        best_rows = None
        for t, per in by_solver.get("forkjoin", {}).items():
            rows = per.get(qn, [])
            if not rows:
                continue
            m = median_ms(rows)
            if best_ms is None or m < best_ms:
                best_ms = m
                best_threads = t
                best_rows = rows
        for threshold, per in by_threshold.items():
            rows = per.get(qn, [])
            if not rows:
                continue
            m = median_ms(rows)
            if best_ms is None or m < best_ms:
                best_ms = m
                best_threads = sweep_threads
                best_rows = rows
        if best_rows:
            fj_work[qid] = (best_threads, best_rows)

    # Fastest StreamSolver configuration: to keep the work histograms directly comparable, use the SAME thread
    # count as forkjoin for that query (stream has no threshold knob, but the per-worker data is taken at that
    # shared thread count from the speedup sweep).
    stream_work = {}
    for qid, (threads, _fj_rows) in fj_work.items():
        qn = int(qid[1:])
        per = by_solver.get("stream", {}).get(threads, {}).get(qn, [])
        if per:
            stream_work[qid] = (threads, per)

    plot_speedup(args.outdir, p, baseline, by_solver, queries_to_plot, solvers)
    plot_threshold(args.outdir, p, sweep_threads, by_threshold, queries_to_plot)

    plot_work(args.outdir, p, fj_work, stream_work, baseline)

    print("graphs written to %s" % args.outdir)


if __name__ == "__main__":
    main()