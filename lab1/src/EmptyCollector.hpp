#pragma once

#include "MetricsCollector.hpp"

#include <array>
#include <cstdint>
#include <limits>
#include <mutex>

namespace collector {
    class emptyCollector final : public metricsCollector {
    public:
        void record(uint64_t value) override;
        snapshot getSnapshot() override;

    private:
        std::array<uint64_t, 256> buckets{};
        uint64_t sum = 0;
        uint64_t count = 0;
        uint64_t mx = 0;
        uint64_t mn = std::numeric_limits<uint64_t>::max();
        std::mutex lock;
    };
} // namespace collector
