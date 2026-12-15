#pragma once

#include <array>
#include <span>

namespace utils
{
    inline uint64_t calculatePercentile(std::span<uint64_t> buckets, uint64_t count, uint64_t percent) 
    {
        const uint64_t threshold = (count * percent + 99) / 100;
        uint64_t accumulator = 0;
        for (uint32_t i = 0; i < buckets.size(); i++) {
            accumulator += buckets[i];
            if (accumulator >= threshold) {
                return i * 4;
            }
        }
        return buckets.size() * 4;
    }
} // namespace utils
