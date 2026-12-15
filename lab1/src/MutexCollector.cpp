#include "MutexCollector.hpp"
#include "Utils.hpp"

#include <algorithm>

namespace collector {
    void mutexCollector::record(uint64_t value) {
        std::lock_guard<std::mutex> guard(lock);
        const auto bucketIndex = std::min(value / 4, 255ULL);
        buckets[bucketIndex]++;
        mx = std::max(mx, value);
        mn = std::min(mn, value);
        sum += value;
        count++;
    }

    snapshot mutexCollector::getSnapshot() {
        std::lock_guard<std::mutex> guard(lock);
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
