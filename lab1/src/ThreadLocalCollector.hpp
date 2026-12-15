#pragma once

#include "MetricsCollector.hpp"

#include <array>
#include <cstdint>
#include <limits>
#include <atomic>
#include <mutex>
#include <vector>
#include <memory>

namespace collector {
    class threadLocalCollector final : public metricsCollector {
    public:
        void record(uint64_t value) override;
        snapshot getSnapshot() override;
        inline uint64_t next_collector_id() {
            static std::atomic<uint64_t> counter{1};
            return counter.fetch_add(1);
        }
    private:
        struct alignas(64) threadState {
            std::array<std::atomic<uint64_t>, 256> buckets{};
            std::atomic<uint64_t> count{0};
            std::atomic<uint64_t> sum{0};
            std::atomic<uint64_t> min{std::numeric_limits<uint64_t>::max()};
            std::atomic<uint64_t> max{0};
        };
        std::mutex list_lock_;
        std::vector<std::unique_ptr<threadState>> all_states_;
        const uint64_t id_ = next_collector_id();
     private:
        threadState* get_my_state();
    };
} // namespace collector
