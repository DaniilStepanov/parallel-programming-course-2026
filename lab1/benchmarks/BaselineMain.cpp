#include "Benchmark.hpp"
#include "SamplesGenerator.hpp"
#include "SingleThreadCollector.hpp"

#include <cstdint>
#include <cstdio>

int main() {
    constexpr uint32_t sampleCount = 1U << 20;
    auto values = generator::zipfDistibution(sampleCount, 1023, 1.15, 42);

    collector::singleThreadCollector collector;
    const uint64_t median = benchmark::measurePoint(collector, values, 1);

    std::printf(
        "Stage 0 baseline: %.3f M ops/s\n",
        static_cast<double>(median) / 1'000'000.0
    );
    return 0;
}
