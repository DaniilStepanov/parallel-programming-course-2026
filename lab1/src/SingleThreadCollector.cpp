#include <algorithm>
#include "SingleThreadCollector.hpp"
#include "Utils.hpp"

namespace collector {
    void singleThreadCollector::record(uint64_t value) {
        const auto bucketIndex = std::min(value / 4, 255ULL);
        buckets[bucketIndex]++;
        mx = std::max(mx, value);
        mn = std::min(mn, value);
        sum += value;
        count++;
    }

    snapshot singleThreadCollector::getSnapshot() {
        return snapshot{
            .buckets = buckets,
            .count = count,
            .sum = sum,
            .min = count == 0 ? 0 : mn,
            .max = mx,
            .p50 = utils::calculatePercentile(buckets, count, 50ULL),
            .p99 = utils::calculatePercentile(buckets, count, 99ULL)
        };
    }
} // namespace collector
