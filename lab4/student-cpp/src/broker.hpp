#pragma once
#include <cstdint>
#include <optional>
#include <stdexcept>
#include <string>
#include <vector>

struct Chunk { std::int64_t tag; std::string id; std::vector<std::string> rows; };
struct Record { int offset; std::string key, category; std::int64_t value; };
enum class State { RECORDS, WAIT, END }; // EOF — макрос стандартной библиотеки.
struct Batch { State state; std::vector<Record> records; };

std::vector<std::string> split(const std::string& s, char delimiter);
struct Disconnected : std::runtime_error { using std::runtime_error::runtime_error; };

class Broker {
    int fd_;
    std::string input_;
    std::string request(const std::string& command);
public:
    Broker(const std::string& host, int port);
    ~Broker();
    Broker(const Broker&) = delete;
    Broker& operator=(const Broker&) = delete;
    void ping();
    std::optional<Chunk> poll();
    void ack(std::int64_t tag);
    void dlq(const std::string& raw);
    void append(int part, const std::string& key, const std::string& category, std::int64_t value);
    int offset(int part);
    Batch read(int part, int offset, int limit);
    void commit(int part, int next);
    void result(int part, const std::string& category, std::int64_t total);
};

int partition(const std::string& category, int partitions);
void map(const Chunk& chunk, int partitions, int level, Broker& broker);
void reduce(int partition, int level, Broker& broker);
