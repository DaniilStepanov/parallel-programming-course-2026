#pragma once

#include <cstdint>
#include "Snapshot.hpp"

namespace collector {
    class metricsCollector {
    public:
        virtual ~metricsCollector() = default;
        virtual void record(uint64_t value) = 0;
        virtual snapshot getSnapshot() = 0;
    };
} // namespace collector
