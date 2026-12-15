#include "EmptyCollector.hpp"
#include "Utils.hpp"

#include <algorithm>

namespace collector {
    void emptyCollector::record(uint64_t value) {
        std::lock_guard<std::mutex> guard(lock);
    }

    snapshot emptyCollector::getSnapshot() {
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
