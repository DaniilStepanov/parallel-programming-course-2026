
#include "collector.h"
#include "generator.h"
#ifdef STRESS_MODE
#include "stress.h"
#endif
#include <algorithm>
#include <atomic>
#include <functional>
#include <iostream>
#include <limits>
#include <memory>
#include <mutex>

constexpr size_t groupSize = 16;
static_assert(bucketsCnt % groupSize == 0);
constexpr size_t groupsCnt = bucketsCnt / groupSize;

struct Buf {
  buckets_t<> buckets_{};
  size_t count_{};
  value_t sum_{};
  value_t min_ = std::numeric_limits<value_t>::max(),
          max_ = std::numeric_limits<value_t>::min();
};

struct cache_friendly MetricsCollectorViewPh4 : MetricsCollectorView {
  void record(value_t value) override {
    int i = -1;
    for (;;) {
      i = active.get().load(std::memory_order::seq_cst);
      inside.store(i, std::memory_order::seq_cst);
#ifndef SKIP_ACTIVE_RECHECK
      if (active.get().load(std::memory_order::seq_cst) == i)
        break;
      inside.store(-1, std::memory_order::release);
#else
      break;
#endif
    }

    Buf &buffer = buf[i];

    const auto bid = std::min(value / bucketRange, bucketsCnt - 1);

    buffer.buckets_[bid]++;
    buffer.sum_ += value;
    buffer.count_++;
    buffer.min_ = std::min(buffer.min_, value);
    buffer.max_ = std::max(buffer.max_, value);

    inside.store(-1, std::memory_order_release);
  }

  MetricsCollectorViewPh4(std::atomic<int> &active) : active(active) {}

private:
  friend struct MetricsCollectorPh4;
  std::atomic<int> inside{-1}; // -1 = нигде, 0 = буфер 0, 1 = буфер 1
  std::array<Buf, 2> buf;
  std::reference_wrapper<std::atomic<int>> active;
};

struct MetricsCollectorPh4 : MetricsCollector {
  Snapshot snapshot() override {
    std::lock_guard lck{mtx};

    int i = active.fetch_xor(1, std::memory_order::seq_cst);

    for (auto &view : views) {
      while (view->inside == i) {
        std::this_thread::yield();
      }

      Buf buf = view->buf[i];

      for (size_t i = 0; i < bucketsCnt; ++i) {
        accum.buckets_[i] += buf.buckets_[i];
      }
      accum.count_ += buf.count_;
      accum.sum_ += buf.sum_;
      accum.min_ = std::min(accum.min_, buf.min_);
      accum.max_ = std::max(accum.max_, buf.max_);

      view->buf[i] = {};
    }

    const auto p50 = calcPerc<0.5>(accum.buckets_) * bucketRange;
    const auto p99 = calcPerc<0.99>(accum.buckets_) * bucketRange;
    return {
        .buckets = accum.buckets_,
        .count = accum.count_,
        .sum = accum.sum_,
        .min = accum.min_,
        .max = accum.max_,
        .p50 = p50,
        .p99 = p99,
    };
  }

  MetricsCollectorView &view() override {
    std::lock_guard lck{mtx};

    views.emplace_back(std::make_unique<MetricsCollectorViewPh4>(active));
    return *views.back();
  }

private:
  Buf accum{};
  std::mutex mtx;
  std::vector<std::unique_ptr<MetricsCollectorViewPh4>> views;
  std::atomic<int> active{};
};

#ifdef STRESS_MODE
#ifdef SKIP_ACTIVE_RECHECK
int main() {
  return runConsistencyStress<MetricsCollectorPh4>("phase4-no-check");
}
#else
int main() { return runConsistencyStress<MetricsCollectorPh4>("phase4"); }
#endif
#else
int main() {
  auto nproc = std::thread::hardware_concurrency();
  for (size_t i = 1; i <= nproc; i <<= 1) {
    auto ops = measure<MetricsCollectorPh4>(i, 1 << 20, 5000, 1000, 5);
    std::cout << "threads = " << i << " ops = " << ops << "\n";
  }
}
#endif
