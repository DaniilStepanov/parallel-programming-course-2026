#pragma once

#include <algorithm>
#include <chrono>
#include <cmath>
#include <cstddef>
#include <latch>
#include <numeric>
#include <random>
#include <thread>
#include <vector>

inline void no_optimize(auto &&value) {
#if defined(__clang__)
  asm volatile("" : "+r,m"(value) : : "memory");
#else
  asm volatile("" : "+m,r"(value) : : "memory");
#endif
}

class ZipfDistribution {
public:
  ZipfDistribution(size_t n, double s) {
    std::vector<double> weights(n, .0);
    for (size_t i = 1; i < n; ++i) {
      weights[i] = 1.0 / std::pow(i, s);
    }
    dist_ =
        std::discrete_distribution<uint64_t>(weights.begin(), weights.end());
  }

  uint64_t operator()(auto &gen) { return dist_(gen); }

private:
  std::discrete_distribution<uint64_t> dist_;
};

double run(auto &collector, size_t threadsCnt,
           const std::vector<uint64_t> &values, uint64_t ms) {
  std::vector<std::jthread> threads;
  std::latch start_flag{1};
  std::atomic_flag stop_flag;
  std::vector<std::atomic<double>> threadResults(threadsCnt);

  /* Threads */
  for (size_t t = 0; t < threadsCnt; ++t) {
    threads.emplace_back(
        [&start_flag, &collector = collector.view(), &values,
         &stop_flag](std::atomic<double> &threadResult, size_t it) {
          uint64_t ops = 0;
          start_flag.wait();

          auto startTime = std::chrono::high_resolution_clock::now();

          while (!stop_flag.test()) {
            collector.record(values[it]);
            ops++;
            it = (it + 1) % values.size();
          }

          auto endTime = std::chrono::high_resolution_clock::now();

          auto s = std::chrono::duration_cast<std::chrono::milliseconds>(
                       endTime - startTime)
                       .count();

          threadResult = ops * 1000. / s;
        },
        std::ref(threadResults[t]), values.size() / threadsCnt);
  }

  start_flag.count_down();
  std::this_thread::sleep_for(std::chrono::milliseconds(ms));
  stop_flag.test_and_set();

  /* Join */
  for (auto &t : threads) {
    t.join();
  }

  no_optimize(collector.snapshot());

  return std::accumulate(threadResults.begin(), threadResults.end(), 0);
}

inline double median(std::vector<double> arr) {
  if (arr.empty())
    return 0.0;

  std::sort(arr.begin(), arr.end());
  size_t n = arr.size();

  if (n % 2 == 1) {
    return arr[n / 2];
  } else {
    return (arr[n / 2 - 1] + arr[n / 2]) / 2.0;
  }
}

template <typename Collector>
double measure(size_t threads, size_t elements, uint64_t warmupTime,
               uint64_t runTime, uint64_t runs) {
  constexpr auto seed = 1984;
  std::mt19937 gen(seed);
  ZipfDistribution zipf(1024, 1.15);

  Collector collector{};

  std::vector<uint64_t> values;
  values.reserve(elements);
  for (size_t i = 0; i < elements; ++i) {
    values.emplace_back(zipf(gen));
  }

  run<Collector>(collector, threads, values, warmupTime);
  std::vector<double> results;
  for (size_t r = 0; r < runs; ++r) {
    results.emplace_back(run<Collector>(collector, threads, values, runTime));
  }
  return median(results);
}
