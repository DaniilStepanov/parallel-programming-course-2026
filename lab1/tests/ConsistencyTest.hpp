#pragma once

#include "MetricsCollector.hpp"

#include <atomic>
#include <cstdint>
#include <cstdio>
#include <latch>
#include <numeric>
#include <span>
#include <thread>
#include <vector>

namespace consistency_test {
    inline uint64_t sumBuckets(const collector::snapshot& snapshot) {
        return std::accumulate(
            snapshot.buckets.begin(), snapshot.buckets.end(), uint64_t{0}
        );
    }

    inline bool run(
        collector::metricsCollector& collector,
        std::span<const uint64_t> values,
        uint32_t writerCount = 4,
        uint32_t snapshotCount = 10'000
    ) {
        std::latch start(1);
        std::atomic<bool> stop{false};
        std::vector<uint64_t> ops(writerCount, 0);
        std::vector<std::thread> writers;

        for (uint32_t k = 0; k < writerCount; ++k) {
            writers.emplace_back([&, k] {
                uint64_t index = (static_cast<uint64_t>(k) * 1000) % values.size();
                start.wait();
                while (!stop.load()) {
                    collector.record(values[index]);
                    ++ops[k];
                    index = (index + 1) % values.size();
                }
            });
        }

        start.count_down();
        uint64_t broken = 0;
        uint64_t less = 0;
        uint64_t greater = 0;

        for (uint32_t i = 0; i < snapshotCount; ++i) {
            const auto snapshot = collector.getSnapshot();
            const uint64_t buckets = sumBuckets(snapshot);
            less += buckets < snapshot.count;
            greater += buckets > snapshot.count;
            broken += buckets != snapshot.count;
        }

        stop.store(true);
        for (auto& writer : writers) {
            writer.join();
        }

        const uint64_t calls = std::accumulate(ops.begin(), ops.end(), uint64_t{0});
        const auto finalSnapshot = collector.getSnapshot();
        const uint64_t finalBuckets = sumBuckets(finalSnapshot);
        const int64_t difference =
            static_cast<int64_t>(finalSnapshot.count) - static_cast<int64_t>(calls);

        std::printf("Broken: %llu/%u (%.2f%%)\n",
            static_cast<unsigned long long>(broken), snapshotCount,
            100.0 * static_cast<double>(broken) / snapshotCount);
        std::printf("sum(buckets) < count: %llu\n",
            static_cast<unsigned long long>(less));
        std::printf("sum(buckets) > count: %llu\n",
            static_cast<unsigned long long>(greater));
        std::printf("Writer calls: %llu, final count: %llu, difference: %lld\n",
            static_cast<unsigned long long>(calls),
            static_cast<unsigned long long>(finalSnapshot.count),
            static_cast<long long>(difference));

        return difference == 0 && finalBuckets == finalSnapshot.count;
    }
} // namespace consistency_test
