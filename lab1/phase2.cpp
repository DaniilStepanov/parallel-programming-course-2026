#include "collector.h"
#include "generator.h"
#ifdef STRESS_MODE
#include "stress.h"
#endif
#include <algorithm>
#include <iostream>

constexpr size_t groupSize = 16;
static_assert(bucketsCnt % groupSize == 0);
constexpr size_t groupsCnt = bucketsCnt / groupSize;

struct MetricsCollectorPh2 : MetricsCollector, MetricsCollectorView {
  void record(value_t value) override {
    const auto bid = std::min(value / bucketRange, bucketsCnt - 1);

    std::lock_guard lck{mtx_[bid % groupSize]};

    buckets_[bid]++;
    sum_ += value;
    count_++;

    for (auto tmp = min_.load();
         !min_.compare_exchange_weak(tmp, std::min(tmp, value));)
      ;
    for (auto tmp = max_.load();
         !max_.compare_exchange_weak(tmp, std::max(tmp, value));)
      ;
  }

  Snapshot snapshot() override {
    auto [buckets, count] = bucketsCopy();
    const auto p50 = perc<0.5>(buckets);
    const auto p99 = perc<0.99>(buckets);
    return {
        .buckets = buckets,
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
  template <double p> value_t perc(const buckets_t<> &buckets) const {
    return calcPerc<p>(buckets) * bucketRange;
  }

  std::pair<buckets_t<>, size_t> bucketsCopy() const {
    std::pair<buckets_t<>, size_t> result;
    buckets_t<> &bucketsCopy = result.first;
    size_t &countCopy = result.second;

    for (size_t group = 0; group < groupsCnt; ++group) {
      std::lock_guard lck{mtx_[group]};

      for (size_t i = group; i < buckets_.size(); i += groupSize) {
        bucketsCopy[i] = buckets_[i];
        countCopy += buckets_[i];
      }
    }

    return result;
  }

  buckets_t<> buckets_{};
  std::atomic<size_t> count_{};
  std::atomic<value_t> sum_{};
  std::atomic<value_t> min_ = std::numeric_limits<value_t>::max(),
                       max_ = std::numeric_limits<value_t>::min();
  mutable std::array<std::mutex, groupsCnt> mtx_{};
};

#ifdef STRESS_MODE
int main() { return runConsistencyStress<MetricsCollectorPh2>("phase2"); }
#else
int main() {
  auto nproc = std::thread::hardware_concurrency();
  for (size_t i = 1; i <= nproc; i <<= 1) {
    auto ops = measure<MetricsCollectorPh2>(i, 1 << 20, 5000, 1000, 5);
    std::cout << "threads = " << i << " ops = " << ops << "\n";
  }
}
#endif
