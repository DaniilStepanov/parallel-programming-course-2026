#include "broker.hpp"
#include <csignal>
#include <cstdio>
#include <cstdlib>
#include <thread>

static void mapper(const std::string& host, int port, int parts, int level) {
    while (true) {
        Broker broker(host, port);
        try {
            while (auto chunk = broker.poll()) map(*chunk, parts, level, broker);
            return;
        } catch (const Disconnected&) {
            // После разрыва заново берём чанк, а не повторяем последнюю команду.
        }
    }
}

template<class Job> static std::thread start(const char* role, int id, Job job) {
    return std::thread([=] {
        try { job(); }
        catch (const std::exception& error) {
            std::fprintf(stderr, "%s-%d: %s\n", role, id, error.what());
            std::_Exit(1);
        }
    });
}

int main(int argc, char** argv) try {
    if (argc != 6) throw std::invalid_argument("HOST PORT NMAP NPART LEVEL");
    std::signal(SIGPIPE, SIG_IGN);
    std::string host = argv[1];
    int port = std::stoi(argv[2]), maps = std::stoi(argv[3]);
    int parts = std::stoi(argv[4]), level = std::stoi(argv[5]);
    if (level == 0) { Broker(host, port).ping(); return 0; }
    std::vector<std::thread> threads;
    for (int i = 0; i < maps; ++i) threads.push_back(start("Map", i, [=] { mapper(host, port, parts, level); }));
    for (int p = 0; p < parts; ++p) threads.push_back(start("Reduce", p, [=] {
        Broker broker(host, port);
        reduce(p, level, broker);
    }));
    for (auto& t : threads) t.join();
} catch (const std::exception& e) {
    std::fprintf(stderr, "%s\n", e.what());
    return 1;
}
