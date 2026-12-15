#pragma once

#include "MetricsCollector.hpp"

#include <array>
#include <atomic>
#include <cstdint>
#include <limits>
#include <memory>
#include <mutex>
#include <vector>

namespace collector {
    class doubleBufferingCollector final : public metricsCollector {
      public:
        void record(uint64_t value) override;
        snapshot getSnapshot() override;

      private:
        inline static std::atomic<uint64_t> nextId{1};
        const uint64_t id = nextId.fetch_add(1, std::memory_order_relaxed);

        struct buffer {
            std::array<uint64_t, 256> buckets{};
            uint64_t count = 0;
            uint64_t sum = 0;
            uint64_t mn = std::numeric_limits<uint64_t>::max();
            uint64_t mx = 0;

            void clear();
        };

        struct alignas(64) threadBuffers {
            std::atomic<int> inside{-1};
            buffer buffers[2];
        };

        threadBuffers* getMyState();

        std::atomic<int> active{0};
        std::mutex snapLock;
        std::vector<std::unique_ptr<threadBuffers>> allStates;

        std::array<uint64_t, 256> globalBuckets{};
        uint64_t globalCount = 0;
        uint64_t globalSum = 0;
        uint64_t globalMin = std::numeric_limits<uint64_t>::max();
        uint64_t globalMax = 0;
    };
} // namespace collector
