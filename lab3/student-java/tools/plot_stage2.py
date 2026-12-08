#!/usr/bin/env python3
"""Benchmarking driver + plotting for lab3 stage2.

Runs the Java stage-2 aggregators (lab3.Harness, e.g. BlockingAggregator and AsyncAggregator) at a set of search
rates through ./run.sh and produces the graphs required by the README:

  1. search rate -> p99 latency, one curve per measured configuration (impl + pool);
  2. search rate -> answered%, with the HOLDS 98 % threshold marked (the break point is where a curve drops below it);
  3. comparison of two blocking-pool sizes (--blocking-pools) to show how the pool shifts the Little's-law limit.

Nothing here is hard-coded to the data: impls, rates, pool sizes and timings all come from the command line and are
re-measured on every run. The airline mock must already be running (./run-mock.sh).
"""
import argparse
import os
import subprocess
import sys

import matplotlib

matplotlib.use("Agg")
import matplotlib.pyplot as plt  # noqa: E402


class Config:
    """One measured configuration: a fully-qualified impl class plus ,--opt pool value."""

    def __init__(self, label, impl, pool):
        self.label = label
        self.impl = impl
        self.pool = pool


def run_harness(args, impl, rate, pool):
    cmd = []
    if args.java:
        cmd += args.java.split()
    else:
        cmd += ["java"]
    if args.enable_assertions:
        cmd.append("-ea")
    cmd += ["-cp", args.classpath, "lab3.Harness",
            "--data", args.data,
            "--host", args.host,
            "--port", str(args.port),
            "--connections", str(args.connections),
            "--impl", impl,
            "--rate", str(rate),
            "--seconds", str(args.seconds),
            "--warmup", str(args.warmup)]
    if pool is not None:
        cmd += ["--opt", "pool=%d" % pool]
    proc = subprocess.run(cmd, capture_output=True, text=True, check=False)
    combined = proc.stdout + proc.stderr
    metric = parse_metric_line(combined)
    if metric is None:
        sys.stderr.write("no metric row for impl %s rate %s (rc=%d):\n%s\n" % (impl, rate, proc.returncode, combined))
        raise RuntimeError("harness produced no metric row")
    return metric


def parse_metric_line(text):
    """Pick the harness metric table row (the line whose first field is a number)."""
    for line in text.splitlines():
        toks = line.split()
        if len(toks) < 14:
            continue
        try:
            rate = float(toks[0])
            n = int(float(toks[1]))
            p50 = float(toks[2])
            p99 = float(toks[3])
            maxms = float(toks[4])
            late = float(toks[5])
            partial = float(toks[6])
            answered = float(toks[7])
            wrong = int(float(toks[8]))
            orphans = int(float(toks[9]))
            limit = int(float(toks[10]))
            req = float(toks[11])
            threads = int(float(toks[12]))
            rss = int(float(toks[13]))
            holds = len(toks) > 14 and toks[14].strip().upper() == "HOLDS"
            return {"rate": rate, "n": n, "p50": p50, "p99": p99, "maxms": maxms, "late": late,
                    "partial": partial, "answered": answered, "wrong": wrong, "orphans": orphans,
                    "limit": limit, "req_srch": req, "threads": threads, "rss": rss, "holds": holds}
        except ValueError:
            continue
    return None


def measure(args, config):
    """Measure one config across the requested rates -> dict rate -> metric dict."""
    out = {}
    for rate in args.rates:
        out[rate] = run_harness(args, config.impl, rate, config.pool)
        print("  %-28s rate=%-5s p99=%.1fms answered=%.2f%% %s"
              % (config.label, rate, out[rate]["p99"], out[rate]["answered"],
                 "HOLDS" if out[rate]["holds"] else "fails"))
    return out


def build_configs(args):
    configs = []
    for impl in args.impls:
        if impl == args.blocking_impl:
            # Show the blocking impl once per pool size on the p99/answered charts.
            for p in args.blocking_pools:
                configs.append(Config("%s pool=%d" % (impl, p), impl, p))
        else:
            configs.append(Config(impl, impl, args.opt_pool))
    return configs


def plot_p99(outdir, configs, data):
    fig, ax = plt.subplots(figsize=(7, 5))
    for c in configs:
        xs = sorted(data[c.label])
        ax.plot(xs, [data[c.label][x]["p99"] for x in xs], "o-", label=c.label)
    ax.set_xlabel("search rate (searches/s)")
    ax.set_ylabel("p99 latency (ms)")
    ax.set_title("Stage 2: p99 latency vs search rate")
    ax.grid(True, alpha=0.3)
    ax.legend()
    fig.tight_layout()
    fig.savefig(os.path.join(outdir, "rate-p99.png"))
    plt.close(fig)


def plot_answered(outdir, configs, data):
    fig, ax = plt.subplots(figsize=(7, 5))
    ax.axhline(98, color="green", ls="--", lw=1, label="HOLDS threshold (>= 98%)")
    for c in configs:
        xs = sorted(data[c.label])
        ax.plot(xs, [data[c.label][x]["answered"] for x in xs], "o-", label=c.label)
    ax.set_xlabel("search rate (searches/s)")
    ax.set_ylabel("answered%")
    ax.set_title("Stage 2: answered% vs search rate (break point)")
    ax.set_ylim(0, 100)
    ax.grid(True, alpha=0.3)
    ax.legend()
    fig.tight_layout()
    fig.savefig(os.path.join(outdir, "rate-answered.png"))
    plt.close(fig)


def plot_pool_compare(outdir, args, pool_data):
    if not args.blocking_pools:
        return
    # pool_data: pool size -> dict rate -> metric, measured for the blocking impl.
    fig, ax = plt.subplots(figsize=(7, 5))
    ax.axhline(98, color="green", ls="--", lw=1, label="HOLDS threshold (>= 98%)")
    for p in sorted(pool_data):
        xs = sorted(pool_data[p])
        ax.plot(xs, [pool_data[p][x]["answered"] for x in xs], "o-", label="pool=%d" % p)
    ax.set_xlabel("search rate (searches/s)")
    ax.set_ylabel("answered%")
    ax.set_title("Stage 2: blocking pool size — Little's law")
    ax.set_ylim(0, 100)
    ax.grid(True, alpha=0.3)
    ax.legend()
    fig.tight_layout()
    fig.savefig(os.path.join(outdir, "pool-compare.png"))
    plt.close(fig)


def main():
    ap = argparse.ArgumentParser(description=__doc__,
                                 formatter_class=argparse.ArgumentDefaultsHelpFormatter)
    ap.add_argument("--data", default="../data", help="data directory with schedule.bin, searches.txt, airlines.conf")
    ap.add_argument("--classpath", default="out", help="compiled classes directory (out/)")
    ap.add_argument("--java", default="", help="optional java command prefix")
    ap.add_argument("--enable-assertions", action="store_true", help="pass -ea to the JVM")
    ap.add_argument("--host", default="127.0.0.1")
    ap.add_argument("--port", type=int, default=7700)
    ap.add_argument("--connections", type=int, default=8)
    ap.add_argument("--impls", default="lab3.aggregator.BlockingAggregator,lab3.aggregator.AsyncAggregator",
                    help="comma-separated impl classes measured on the p99/answered charts")
    ap.add_argument("--blocking-impl", default="lab3.aggregator.BlockingAggregator",
                    help="impl class used for the pool-size comparison chart")
    ap.add_argument("--rates", default="25,50,75,100,200,300,400",
                    help="comma-separated search rates (searches/s)")
    ap.add_argument("--seconds", type=int, default=10, help="measured seconds per rate")
    ap.add_argument("--warmup", type=int, default=3, help="warmup seconds per rate")
    ap.add_argument("--opt-pool", type=int, default=None,
                    help="--opt pool value for each impl on the p99/answered charts (None = impl default)")
    ap.add_argument("--blocking-pools", default="100,200",
                    help="comma-separated pool sizes for the pool-comparison chart")
    ap.add_argument("--outdir", default="bench_out/stage2", help="directory for the generated PNGs")
    args = ap.parse_args()

    args.impls = [i.strip() for i in args.impls.split(",") if i.strip()]
    args.rates = sorted({int(float(r)) for r in args.rates.split(",") if r.strip()})
    args.blocking_pools = sorted({int(p) for p in args.blocking_pools.split(",") if p.strip()})

    configs = build_configs(args)

    print("plot_stage2: impls=%s rates=%s seconds=%d warmup=%d blocking_pools=%s"
          % (args.impls, args.rates, args.seconds, args.warmup, args.blocking_pools))
    os.makedirs(args.outdir, exist_ok=True)

    data = {}
    for c in configs:
        print("measuring %s" % c.label)
        data[c.label] = measure(args, c)

    # Pool-compare reuses the blocking impl curves already measured for the p99/answered charts.
    pool_data = {c.pool: data[c.label] for c in configs if c.impl == args.blocking_impl}

    plot_p99(args.outdir, configs, data)
    plot_answered(args.outdir, configs, data)
    plot_pool_compare(args.outdir, args, pool_data)

    print("graphs written to %s" % args.outdir)


if __name__ == "__main__":
    main()