#pragma once

#include "MetricsCollector.hpp"

#include <atomic>
#include <chrono>
#include <cstdint>
#include <cstdio>
#include <latch>
#include <span>
#include <thread>
#include <vector>
#include <range/v3/numeric/accumulate.hpp>
#include <range/v3/algorithm/sort.hpp>

namespace benchmark {
    inline uint64_t run(
        collector::metricsCollector& collector, 
        std::span<const uint64_t> values,
        const uint32_t threadCount, 
        std::chrono::seconds duration
    ) {
        std::latch start(1);
        std::atomic<bool> stop{false};
        std::vector<uint64_t> ops(threadCount);
        std::vector<std::thread> threads;
        threads.reserve(threadCount);
        for (uint32_t k = 0; k < threadCount; k++) {
            threads.emplace_back([&, k]() {
                std::uint64_t localCount = 0;
                std::uint64_t index = (k * 1000) % values.size();
                start.wait();
                while (!stop.load(std::memory_order_relaxed)) {
                    collector.record(values[index]);
                    localCount++;
                    index++;
                    if (index == values.size()) {
                        index = 0;
                    }
                }
                ops[k] = localCount;
            });
        }
        const auto t0 = std::chrono::steady_clock::now();
        start.count_down();
        std::this_thread::sleep_for(duration);
        stop.store(true, std::memory_order_relaxed);
        const auto t1 = std::chrono::steady_clock::now();
        for (auto& thread : threads) {
            thread.join();
        }
        const uint64_t sum = ranges::accumulate(ops, std::uint64_t{0});
        const double elapsed = std::chrono::duration<double>(t1 - t0).count();
        return static_cast<uint64_t>(static_cast<double>(sum) / elapsed);
    }
    
    inline uint64_t measurePoint(
        collector::metricsCollector& collector,
        std::span<const uint64_t> values,
        uint32_t threadCount
    ) {
        std::printf("Warmup: T=%u, 5 s\n", threadCount);
        run(collector, values, threadCount, std::chrono::seconds{5});
        std::vector<uint64_t> results;
        for (uint32_t i = 0; i < 5; i++) {
            const auto result = run(collector, values, threadCount, std::chrono::seconds{5});
            results.emplace_back(result);
        }
        const auto snapshot = collector.getSnapshot();
        std::printf("Collector snapshot count = %llu\n", static_cast<unsigned long long>(snapshot.count));
        ranges::sort(results);
        return results[results.size() / 2];
    }
} // namespace benchmark
