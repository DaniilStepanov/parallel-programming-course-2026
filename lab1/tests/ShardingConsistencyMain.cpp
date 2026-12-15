#include "ConsistencyTest.hpp"
#include "SamplesGenerator.hpp"
#include "ShardingCollector.hpp"

int main() {
    auto values = generator::zipfDistibution(1U << 20, 1023, 1.15, 42);
    collector::shardingCollector collector;
    return consistency_test::run(collector, values) ? 0 : 1;
}
