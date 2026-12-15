#pragma once

#include <absl/random/zipf_distribution.h>
#include <range/v3/range/conversion.hpp>
#include <range/v3/view/generate_n.hpp>

#include <cstdint>
#include <random>
#include <vector>

namespace generator {
    auto zipfDistibution(uint32_t numSamples, uint32_t maxValue, double exponent, uint32_t seed) {
        std::mt19937_64 generator(seed);
        absl::zipf_distribution<std::uint16_t> zipf(
            static_cast<std::uint16_t>(maxValue - 1),
            exponent,
            1.0
        );
        return ranges::views::generate_n(
            [&] { return static_cast<uint64_t>(zipf(generator)) + 1; },
            numSamples
        ) | ranges::to_vector;
    }
}
