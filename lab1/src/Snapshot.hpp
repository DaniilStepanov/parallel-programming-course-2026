#pragma once

#include <array>
#include <cstdint>


namespace collector {
    struct snapshot {
        std::array<uint64_t, 256> buckets;
        uint64_t count;
        uint64_t sum;
        uint64_t min;
        uint64_t max;
        uint64_t p50;
        uint64_t p99;        
    
    };
} // namespace collector
