from pathlib import Path

import matplotlib.pyplot as plt


threads = [1, 2, 4, 8, 16]
results = {
    "Baseline": [280.643, None, None, None, None],
    "Empty lock": [114.429, 65.325, 36.405, 52.159, 54.282],
    "Global mutex": [105.980, 57.234, 29.223, 37.580, 37.333],
    "Sharding": [96.929, 25.934, 23.816, 17.738, 17.036],
    "Thread-local": [243.042, 476.778, 904.642, 1236.927, 1259.710],
    "Double buffering": [200.840, 411.732, 791.593, 932.694, 1091.543],
}

for name, values in results.items():
    x = [count for count, value in zip(threads, values) if value is not None]
    y = [value for value in values if value is not None]
    plt.plot(x, y, marker="o", linewidth=2, label=name)

plt.title("Collector throughput by thread count")
plt.xlabel("Number of threads")
plt.ylabel("Throughput (million record() calls/sec)")
plt.xticks(threads, threads)
plt.grid(axis="y", alpha=0.3)
plt.legend()
plt.tight_layout()
plt.savefig(Path(__file__).with_name("benchmark_results.png"), dpi=160)
