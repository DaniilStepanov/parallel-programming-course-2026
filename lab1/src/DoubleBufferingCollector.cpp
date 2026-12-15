#include "DoubleBufferingCollector.hpp"
#include "Utils.hpp"

#include <algorithm>
#include <thread>

namespace collector {
    void doubleBufferingCollector::buffer::clear() {
        buckets.fill(0);
        count = 0;
        sum = 0;
        mn = std::numeric_limits<uint64_t>::max();
        mx = 0;
    }

    doubleBufferingCollector::threadBuffers* doubleBufferingCollector::getMyState() {
        struct tlsSlot {
            uint64_t collectorId = 0;
            threadBuffers* state = nullptr;
        };
        static thread_local tlsSlot slot;
        if (slot.collectorId != id || slot.state == nullptr) {
            auto state = std::make_unique<threadBuffers>();
            auto* raw = state.get();
            {
                std::lock_guard<std::mutex> guard(snapLock);
                allStates.push_back(std::move(state));
            }
            slot.collectorId = id;
            slot.state = raw;
        }
        return slot.state;
    }

    void doubleBufferingCollector::record(uint64_t value) {
        threadBuffers* state = getMyState();
        int bufferIndex;
        for (;;) {
            bufferIndex = active.load();
            state->inside.store(bufferIndex);
#ifndef DISABLE_ACTIVE_RECHECK
            if (active.load() == bufferIndex) {
                break;
            }
            state->inside.store(-1, std::memory_order_release);
#else
        break;
#endif
        }

        buffer& target = state->buffers[bufferIndex];
        const uint64_t bucketIndex = std::min(value / 4, uint64_t{255});
        ++target.buckets[bucketIndex];
        ++target.count;
        target.sum += value;
        target.mn = std::min(target.mn, value);
        target.mx = std::max(target.mx, value);
        state->inside.store(-1, std::memory_order_release);
    }

    snapshot doubleBufferingCollector::getSnapshot() {
        std::lock_guard<std::mutex> guard(snapLock);
        const int oldBufferIndex = active.load();
        active.store(1 - oldBufferIndex);

        for (const auto& state : allStates) {
            while (state->inside.load() == oldBufferIndex) {
                std::this_thread::yield();
            }

            const buffer& frozen = state->buffers[oldBufferIndex];
            for (size_t i = 0; i < globalBuckets.size(); ++i) {
                globalBuckets[i] += frozen.buckets[i];
            }
            globalCount += frozen.count;
            globalSum += frozen.sum;
            globalMin = std::min(globalMin, frozen.mn);
            globalMax = std::max(globalMax, frozen.mx);
            state->buffers[oldBufferIndex].clear();
        }

        return snapshot{
            .buckets = globalBuckets,
            .count = globalCount,
            .sum = globalSum,
            .min = globalMin,
            .max = globalMax,
            .p50 = utils::calculatePercentile(globalBuckets, globalCount, 50),
            .p99 = utils::calculatePercentile(globalBuckets, globalCount, 99)
        };
    }
} // namespace collector
