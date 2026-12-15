#pragma once

#include <array>
#include <cmath>
#include <cstdint>
#include <span>
#include <stddef.h>

#define cache_friendly alignas(64)

static constexpr size_t bucketsCnt = 256;
static constexpr uint64_t bucketRange = 4;
using value_t = uint64_t;
template <typename val = value_t> using buckets_t = std::array<val, bucketsCnt>;

struct Snapshot {
  buckets_t<> buckets;
  size_t count;
  value_t sum;
  value_t min;
  value_t max;
  value_t p50;
  value_t p99;
};

class MetricsCollectorView {
public:
  virtual ~MetricsCollectorView() = default;
  virtual void record(value_t value) = 0;
};

class MetricsCollector {
public:
  virtual ~MetricsCollector() = default;
  virtual MetricsCollectorView &view() = 0;
  virtual Snapshot snapshot() = 0;
};

template <double p> value_t calcPerc(std::span<const value_t> data) {
  value_t count = 0;
  for (size_t i = 0; i < data.size(); ++i) {
    count += data[i];
  }

  value_t threshold = std::ceil(count * p);
  value_t accum = 0;
  for (size_t i = 0; i < data.size(); ++i) {
    accum += data[i];
    if (accum >= threshold) {
      return i;
    }
  }
  return data.size() - 1;
}
