#include "collector.h"
#include "generator.h"
#include <algorithm>
#include <iostream>

struct MetricsCollectorPh1 : MetricsCollector, MetricsCollectorView {
  void record(value_t value) override {
    std::lock_guard lck{mtx_};

#ifndef IDLE
    const auto bid = std::min(value / bucketRange, bucketsCnt - 1);
    buckets_[bid]++;
    sum_ += value;
    count_++;
    min_ = std::min(min_, value);
    max_ = std::max(max_, value);
#endif
  }

  Snapshot snapshot() override {
    std::lock_guard lck{mtx_};

    const auto p50 = perc<0.5>();
    const auto p99 = perc<0.99>();
    return {
        .buckets = buckets_,
        .count = count_,
        .sum = sum_,
        .min = min_,
        .max = max_,
        .p50 = p50,
        .p99 = p99,
    };
  }

  MetricsCollectorView &view() override { return *this; }

private:
  template <double p> value_t perc() const {
    return calcPerc<p>(buckets_) * bucketRange;
  }

  buckets_t<> buckets_{};
  size_t count_{};
  value_t sum_{};
  value_t min_ = std::numeric_limits<value_t>::max(),
          max_ = std::numeric_limits<value_t>::min();
  mutable std::mutex mtx_{};
};

int main() {
  auto nproc = std::thread::hardware_concurrency();
  for (size_t i = 1; i <= nproc; i <<= 1) {
    auto ops = measure<MetricsCollectorPh1>(i, 1 << 20, 5000, 1000, 5);
    std::cout << "threads = " << i << " ops = " << ops << "\n";
  }
}
