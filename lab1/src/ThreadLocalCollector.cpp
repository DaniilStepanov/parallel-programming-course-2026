#include <algorithm>
#include "ThreadLocalCollector.hpp"
#include "Utils.hpp"

namespace collector {
    namespace {
        inline void relaxed_add(std::atomic<uint64_t>& c, uint64_t delta) {
            c.store(c.load(std::memory_order_relaxed) + delta, std::memory_order_relaxed);
        }
    }

    threadLocalCollector::threadState* threadLocalCollector::get_my_state() {
        struct TLSSlot { uint64_t id = 0; threadState* state = nullptr; };
        static thread_local TLSSlot slot;
        if (slot.id != id_) {
            auto s = std::make_unique<threadState>();
            threadState* raw = s.get();
            {
                std::lock_guard<std::mutex> g(list_lock_);
                all_states_.push_back(std::move(s));
            }
            slot.id = id_;
            slot.state = raw;
        }
        return slot.state;
    }

    void threadLocalCollector::record(uint64_t value) {
        threadState* s = get_my_state();
        uint64_t b = std::min(value / 4, (uint64_t)255);

        relaxed_add(s->buckets[b], 1);
        relaxed_add(s->count, 1);
        relaxed_add(s->sum, value);

        if (value < s->min.load(std::memory_order_relaxed)) {
            s->min.store(value, std::memory_order_relaxed);
        }
        if (value > s->max.load(std::memory_order_relaxed)) {
            s->max.store(value, std::memory_order_relaxed);
        }
    }

    snapshot threadLocalCollector::getSnapshot() {
        std::array<uint64_t, 256> buckets{};
        uint64_t count = 0;
        uint64_t sum = 0;
        uint64_t min = std::numeric_limits<uint64_t>::max();
        uint64_t max = 0;
        std::vector<threadState*> statesCopy;
        {
            std::lock_guard<std::mutex> lock(list_lock_);
            statesCopy.reserve(all_states_.size());
            for (const auto& state : all_states_)
                statesCopy.push_back(state.get());
        }
        for (const auto* state : statesCopy) {
            for (uint32_t i = 0; i < 256; i++) {
                buckets[i] += state->buckets[i].load(std::memory_order_relaxed);
            }
            count += state->count.load(std::memory_order_relaxed);
            sum += state->sum.load(std::memory_order_relaxed);
            min = std::min(min, state->min.load(std::memory_order_relaxed));
            max = std::max(max, state->max.load(std::memory_order_relaxed));
        }
        return snapshot{
            .buckets = buckets,
            .count = count,
            .sum = sum,
            .min = min,
            .max = max,
            .p50 = utils::calculatePercentile(buckets, count, 50ULL),
            .p99 = utils::calculatePercentile(buckets, count, 99ULL)
        };
    }
} // namespace collector
