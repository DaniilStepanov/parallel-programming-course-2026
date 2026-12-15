#include "broker.hpp"

int partition([[maybe_unused]] const std::string& category, [[maybe_unused]] int partitions) {
    throw std::logic_error("TODO: partition");
}

void map([[maybe_unused]] const Chunk& chunk, [[maybe_unused]] int partitions,
         [[maybe_unused]] int level, [[maybe_unused]] Broker& broker) {
    throw std::logic_error("TODO: map");
}

void reduce([[maybe_unused]] int partition, [[maybe_unused]] int level, [[maybe_unused]] Broker& broker) {
    throw std::logic_error("TODO: reduce");
}
