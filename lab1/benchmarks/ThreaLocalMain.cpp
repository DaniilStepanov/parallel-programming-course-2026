#include "Benchmark.hpp"
#include "ThreadLocalCollector.hpp"
#include "SamplesGenerator.hpp"

#include <array>
#include <cstdint>
#include <cstdio>

int main() {
    constexpr uint32_t sampleCount = 1U << 20;
    constexpr std::array<uint32_t, 5> threadCounts{1, 2, 4, 8, 16};
    auto values = generator::zipfDistibution(sampleCount, 1023, 1.15, 42);

    for (const uint32_t threadCount : threadCounts) {
        collector::threadLocalCollector collector;
        const uint64_t median = benchmark::measurePoint(collector, values, threadCount);

        std::printf(
            "ThreadLocal T=%u: %.3f M ops/s\n",
            threadCount,
            static_cast<double>(median) / 1'000'000.0
        );
    }
    return 0;
}
