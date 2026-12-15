#include "ShardingCollector.hpp"
#include "Utils.hpp"

#include <algorithm>

namespace collector {
    void shardingCollector::record(uint64_t value) {
        const auto bucketIndex = std::min(value / 4, 255ULL);
        const auto groudIndex = bucketIndex % 16;
        {
            std::lock_guard<std::mutex> lock(groups[groudIndex]);
            buckets[bucketIndex]++;                                        
        }
        uint64_t minValue;
        while (value < (minValue = mn.load()))
        {
            mn.compare_exchange_weak(minValue, value);
        }
        uint64_t maxValue;
        while (value > (maxValue = mx.load()))
        {
            mx.compare_exchange_weak(maxValue, value);
        }
        sum.fetch_add(value);
        count.fetch_add(1);
    }

    snapshot shardingCollector::getSnapshot() {
        std::array<uint64_t, 256> bucketsCopy{};
        for (uint32_t group = 0; group < groups.size(); group++) {
            std::lock_guard<std::mutex> lock(groups[group]);
            for (uint32_t bucket = group; bucket < 256; bucket += 16) {
                bucketsCopy[bucket] = buckets[bucket];
            }
        }
        const uint64_t countValue = count.load(std::memory_order_relaxed);
        return snapshot{
            .buckets = bucketsCopy,
            .count = countValue,
            .sum = sum.load(),
            .min = mn.load(),
            .max = mx.load(),
            .p50 = utils::calculatePercentile(bucketsCopy, countValue, 50ULL),
            .p99 = utils::calculatePercentile(bucketsCopy, countValue, 99ULL)
        };
    }
} // namespace collector
