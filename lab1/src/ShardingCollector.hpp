#pragma once

#include "MetricsCollector.hpp"

#include <array>
#include <cstdint>
#include <limits>
#include <mutex>
#include <atomic>

namespace collector {
    class shardingCollector final : public metricsCollector {
    public:
        void record(uint64_t value) override;
        snapshot getSnapshot() override;

    private:
        std::array<uint64_t, 256> buckets{};
        std::array<std::mutex, 16> groups{};
        std::atomic<uint64_t> sum{0};
        std::atomic<uint64_t> count{0};
        std::atomic<uint64_t> mx{0};
        std::atomic<uint64_t> mn{std::numeric_limits<uint64_t>::max()};
    };
} // namespace collector
