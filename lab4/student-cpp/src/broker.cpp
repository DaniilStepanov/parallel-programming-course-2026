#include "broker.hpp"
#include <arpa/inet.h>
#include <netinet/tcp.h>
#include <sys/socket.h>
#include <unistd.h>
#include <cerrno>
#include <chrono>
#include <cstring>
#include <thread>

using std::to_string;
using namespace std::chrono_literals;

std::vector<std::string> split(const std::string& s, char delimiter) {
    std::vector<std::string> fields;
    std::size_t start = 0;
    while (true) {
        auto end = s.find(delimiter, start);
        fields.push_back(s.substr(start, end - start));
        if (end == s.npos) return fields;
        start = end + 1;
    }
}

Broker::Broker(const std::string& host, int port) {
    sockaddr_in addr{};
    addr.sin_family = AF_INET;
    addr.sin_port = htons(port);
    if (inet_pton(AF_INET, host.c_str(), &addr.sin_addr) != 1) throw std::runtime_error("Нужен IPv4-адрес брокера");
    fd_ = socket(AF_INET, SOCK_STREAM, 0);
    if (fd_ < 0) throw std::runtime_error(strerror(errno));
    int on = 1;
    if (setsockopt(fd_, IPPROTO_TCP, TCP_NODELAY, &on, sizeof(on)) < 0 ||
        connect(fd_, reinterpret_cast<sockaddr*>(&addr), sizeof(addr)) < 0) {
        std::string error = strerror(errno);
        close(fd_);
        throw std::runtime_error(error);
    }
}
Broker::~Broker() { close(fd_); }

std::string Broker::request(const std::string& command) {
    std::string wire = command + "\n";
    for (std::size_t start = 0; start < wire.size();) {
        auto n = send(fd_, wire.data() + start, wire.size() - start, 0);
        if (n < 0 && errno == EINTR) continue;
        if (n <= 0) throw Disconnected("Не удалось отправить запрос");
        start += static_cast<std::size_t>(n);
    }
    while (true) {
        auto end = input_.find('\n');
        if (end != input_.npos) {
            auto reply = input_.substr(0, end);
            input_.erase(0, end + 1);
            if (reply.starts_with("ERR")) throw std::runtime_error(reply);
            return reply;
        }
        char buf[8192];
        auto n = recv(fd_, buf, sizeof(buf), 0);
        if (n < 0 && errno == EINTR) continue;
        if (n <= 0) throw Disconnected("Брокер закрыл соединение");
        input_.append(buf, static_cast<std::size_t>(n));
    }
}

static void expect(const std::string& reply, const std::string& wanted) {
    if (reply != wanted) throw std::runtime_error("Ожидалось " + wanted + ", получено: " + reply);
}
void Broker::ping() { expect(request("PING"), "PONG"); }
std::optional<Chunk> Broker::poll() {
    while (true) {
        auto r = request("POLL map_chunks");
        if (r == "DONE") return {};
        if (r == "EMPTY") { std::this_thread::sleep_for(5ms); continue; }
        if (!r.starts_with("MSG ")) throw std::runtime_error(r);
        auto end_tag = r.find(' ', 4), end_id = r.find(' ', end_tag + 1);
        if (end_tag == r.npos || end_id == r.npos) throw std::runtime_error("Неверный MSG");
        return Chunk{std::stoll(r.substr(4, end_tag - 4)), r.substr(end_tag + 1, end_id - end_tag - 1), split(r.substr(end_id + 1), '|')};
    }
}
void Broker::ack(std::int64_t tag) { expect(request("ACK map_chunks " + to_string(tag)), "OK"); }
void Broker::dlq(const std::string& raw) { expect(request("DLQ " + raw), "OK"); }
void Broker::append(int part, const std::string& key, const std::string& cat, std::int64_t value) {
    auto r = request("APPEND shuffle " + to_string(part) + " " + key + " " + cat + " " + to_string(value));
    if (!r.starts_with("OK ")) throw std::runtime_error(r);
}
int Broker::offset(int part) {
    auto r = request("OFFSET " + to_string(part));
    if (!r.starts_with("OFFSET ")) throw std::runtime_error(r);
    return std::stoi(r.substr(7));
}
Batch Broker::read(int part, int offset, int limit) {
    auto r = request("READ " + to_string(part) + " " + to_string(offset) + " " + to_string(limit));
    if (r == "EOF") return {State::END, {}};
    if (r == "WAIT") return {State::WAIT, {}};
    if (!r.starts_with("RECORDS ")) throw std::runtime_error(r);
    auto sep = r.find(' ', 8);
    if (sep == r.npos) throw std::runtime_error("Неверный RECORDS");
    Batch batch{State::RECORDS, {}};
    for (const auto& item : split(r.substr(sep + 1), ';')) {
        auto f = split(item, ',');
        if (f.size() != 4) throw std::runtime_error("Неверная запись журнала");
        batch.records.push_back({std::stoi(f[0]), f[1], f[2], std::stoll(f[3])});
    }
    if (std::stoul(r.substr(8, sep - 8)) != batch.records.size()) throw std::runtime_error("Неверный размер пачки");
    return batch;
}
void Broker::commit(int part, int next) { expect(request("COMMIT " + to_string(part) + " " + to_string(next)), "OK"); }
void Broker::result(int part, const std::string& cat, std::int64_t total) {
    expect(request("RESULT " + to_string(part) + " " + cat + " " + to_string(total)), "OK");
}
