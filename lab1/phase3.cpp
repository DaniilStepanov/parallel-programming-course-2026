#include "collector.h"
#include "generator.h"
#ifdef STRESS_MODE
#include "stress.h"
#endif
#include <algorithm>
#include <atomic>
#include <iostream>
#include <memory>

constexpr size_t groupSize = 16;
static_assert(bucketsCnt % groupSize == 0);
constexpr size_t groupsCnt = bucketsCnt / groupSize;

inline void relaxed_bin(std::atomic<uint64_t> &a, uint64_t b, auto op) {
  a.store(op(a.load(std::memory_order_relaxed), b), std::memory_order_relaxed);
}

struct cache_friendly MetricsCollectorViewPh3 : MetricsCollectorView {
  void record(value_t value) {
    const auto bid = std::min(value / bucketRange, bucketsCnt - 1);

    /* No CAS, cz only one writer */
    relaxed_bin(buckets_[bid], 1, std::plus{});
    relaxed_bin(sum_, value, std::plus{});
    relaxed_bin(count_, 1, std::plus{});

    relaxed_bin(min_, value,
                [](uint64_t x, uint64_t y) { return std::min(x, y); });
    relaxed_bin(max_, value,
                [](uint64_t x, uint64_t y) { return std::max(x, y); });
  }

private:
  friend struct MetricsCollectorPh3;

  buckets_t<std::atomic<value_t>> buckets_{};
  std::atomic<size_t> count_{};
  std::atomic<value_t> sum_{};
  std::atomic<value_t> min_ = std::numeric_limits<value_t>::max(),
                       max_ = std::numeric_limits<value_t>::min();
};

struct MetricsCollectorPh3 : MetricsCollector {
  Snapshot snapshot() override {
    std::lock_guard lck{mtx};

    buckets_t bucketsCopy{};
    size_t countCopy{};
    value_t sumCopy{};
    value_t minCopy = std::numeric_limits<value_t>::max(),
            maxCopy = std::numeric_limits<value_t>::min();

    for (auto &view : views) {
      for (size_t i = 0; i < bucketsCnt; ++i) {
        bucketsCopy[i] += view->buckets_[i].load(std::memory_order::relaxed);
      }
      countCopy += view->count_.load(std::memory_order::relaxed);
      sumCopy += view->sum_.load(std::memory_order::relaxed);
      minCopy = std::min(minCopy, view->min_.load(std::memory_order::relaxed));
      maxCopy = std::max(maxCopy, view->max_.load(std::memory_order::relaxed));
    }

    const auto p50 = calcPerc<0.5>(bucketsCopy) * bucketRange;
    const auto p99 = calcPerc<0.99>(bucketsCopy) * bucketRange;
    return {
        .buckets = bucketsCopy,
        .count = countCopy,
        .sum = sumCopy,
        .min = minCopy,
        .max = maxCopy,
        .p50 = p50,
        .p99 = p99,
    };
  }

  MetricsCollectorView &view() override {
    std::lock_guard lck{mtx};

    views.emplace_back(std::make_unique<MetricsCollectorViewPh3>());
    return *views.back();
  }

private:
  mutable std::mutex mtx;
  std::vector<std::unique_ptr<MetricsCollectorViewPh3>> views;
};

#ifdef STRESS_MODE
int main() { return runConsistencyStress<MetricsCollectorPh3>("phase3"); }
#else
int main() {
  auto nproc = std::thread::hardware_concurrency();
  for (size_t i = 1; i <= nproc; i <<= 1) {
    auto ops = measure<MetricsCollectorPh3>(i, 1 << 20, 5000, 1000, 5);
    std::cout << "threads = " << i << " ops = " << ops << "\n";
  }
}
#endif
