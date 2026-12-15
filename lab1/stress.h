#pragma once

#include "collector.h"

#include <atomic>
#include <cstdint>
#include <iostream>
#include <latch>
#include <numeric>
#include <thread>
#include <vector>

template <typename Collector>
int runConsistencyStress(const char *name,
                         unsigned writersCnt = 4,
                         unsigned snapshotsCnt = 10000) {
  Collector collector;

  std::vector<MetricsCollectorView *> views;
  views.reserve(writersCnt);
  for (unsigned i = 0; i < writersCnt; ++i) {
    views.push_back(&collector.view());
  }

  std::vector<uint64_t> values(1024);
  for (size_t i = 0; i < values.size(); ++i) {
    values[i] = i;
  }

  std::latch ready{writersCnt};
  std::latch start{1};
  std::atomic<bool> stop{false};
  std::vector<std::atomic<uint64_t>> calls(writersCnt);
  std::vector<std::jthread> threads;
  threads.reserve(writersCnt);

  for (unsigned w = 0; w < writersCnt; ++w) {
    threads.emplace_back([&, w] {
      uint64_t local = 0;
      uint64_t idx = (w * 97) % values.size();

      ready.count_down();
      start.wait();

      while (!stop.load(std::memory_order::relaxed)) {
        views[w]->record(values[idx]);
        ++local;
        idx = (idx + 1) % values.size();
      }

      calls[w].store(local, std::memory_order::relaxed);
    });
  }

  ready.wait();
  start.count_down();

  uint64_t broken = 0;
  uint64_t less = 0;
  uint64_t greater = 0;

  for (unsigned s = 0; s < snapshotsCnt; ++s) {
    Snapshot snap = collector.snapshot();
    const uint64_t bucketSum =
        std::accumulate(snap.buckets.begin(), snap.buckets.end(), uint64_t{0});

    if (bucketSum != snap.count) {
      ++broken;
      if (bucketSum < snap.count) {
        ++less;
      } else {
        ++greater;
      }
    }

    if ((s & 0xFF) == 0) {
      std::this_thread::yield();
    }
  }

  stop.store(true, std::memory_order::relaxed);
  for (auto &t : threads) {
    t.join();
  }

  Snapshot finalSnap = collector.snapshot();
  uint64_t actualCalls = 0;
  for (auto &c : calls) {
    actualCalls += c.load(std::memory_order::relaxed);
  }

  const long long diff = static_cast<long long>(finalSnap.count) -
                         static_cast<long long>(actualCalls);

  std::cout << "name = " << name << "\n";
  std::cout << "snapshots = " << snapshotsCnt << "\n";
  std::cout << "broken = " << broken << "\n";
  std::cout << "sum_lt_count = " << less << "\n";
  std::cout << "sum_gt_count = " << greater << "\n";
  std::cout << "actual_calls = " << actualCalls << "\n";
  std::cout << "final_count = " << finalSnap.count << "\n";
  std::cout << "count_diff = " << diff << "\n";

  return (broken == 0 && diff == 0) ? 0 : 1;
}
