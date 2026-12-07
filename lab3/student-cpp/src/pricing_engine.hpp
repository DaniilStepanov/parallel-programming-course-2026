#pragma once

#include <boost/asio.hpp>

#include <deque>
#include <functional>
#include <memory>
#include <stop_token>
#include <thread>
#include <unordered_map>
#include <vector>

#include "aggregator.hpp"

namespace pricing {

namespace asio = boost::asio;
using Done = std::function<void(lab3::answer)>;

struct Request {
    lab3::price_key key;
    lab3::price_result result;
};

struct SearchState {
    std::shared_ptr<const lab3::search> input;
    Done done;
    std::vector<Request> requests;
    std::vector<std::vector<std::size_t>> route_requests;
    asio::steady_timer timer;
    std::stop_source stop;
    lab3::clock::time_point created = lab3::clock::now();
    lab3::clock::time_point cutoff;
    std::size_t remaining = 0;
    int active = 0;
    bool expired = false;
    bool finished = false;

    SearchState(
        asio::io_context& io,
        std::shared_ptr<const lab3::search> search,
        Done callback,
        int margin_ms
    );

    lab3::answer answer() const;
};

struct Job {
    std::shared_ptr<SearchState> search;
    std::size_t request;
    std::size_t airline;
    lab3::clock::time_point started;
};

struct Airline {
    std::string name;
    int limit = 0;
    int active = 0;
    int peak = 0;
    std::deque<Job> queue;
    std::uint64_t started = 0;
    std::uint64_t expired = 0;
    double service_ms = 0;
    double queue_ms = 0;
};

class Engine : public lab3::aggregator {
public:
    void search(std::shared_ptr<const lab3::search> input, Done done) override;

protected:
    Engine(
        lab3::kit& kit,
        std::string name,
        int capacity
    );
    void start();
    void shutdown();
    void complete(
        Job job,
        lab3::price_result result,
        int attempts,
        bool failed = false
    );
    virtual void launch(Job job) = 0;

    lab3::kit& kit_;
    asio::io_context io_;
    int capacity_;

private:
    void begin(std::shared_ptr<const lab3::search> input, Done done);
    void pump();
    void expire(const std::shared_ptr<SearchState>& state);
    void finish(const std::shared_ptr<SearchState>& state);
    void print_metrics() const;

    std::string name_;
    int margin_ms_;
    asio::executor_work_guard<asio::io_context::executor_type> work_;
    std::thread loop_;
    std::vector<Airline> airlines_;
    std::unordered_map<std::string, std::size_t> airline_ids_;
    std::unordered_map<std::uint64_t, std::shared_ptr<SearchState>> searches_;
    std::size_t next_airline_ = 0;
    int active_ = 0;
    int peak_ = 0;
    bool closing_ = false;
    lab3::clock::time_point started_ = lab3::clock::now();
    std::uint64_t search_count_ = 0;
    std::uint64_t keys_ = 0;
    std::uint64_t flights_ = 0;
    std::uint64_t attempts_ = 0;
    std::uint64_t errors_ = 0;
};

int positive_option(
    const lab3::kit& kit,
    const std::string& name,
    int fallback
);

}
