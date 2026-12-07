#include "pricing_engine.hpp"

#include <algorithm>
#include <chrono>
#include <iomanip>
#include <iostream>
#include <stdexcept>
#include <utility>

namespace pricing {

int positive_option(
    const lab3::kit& kit,
    const std::string& name,
    int fallback
) {
    int value = kit.int_option(name, fallback);
    if (value <= 0) {
        throw std::invalid_argument(name + " must be positive");
    }
    return value;
}

SearchState::SearchState(
    asio::io_context& io,
    std::shared_ptr<const lab3::search> search,
    Done callback,
    int margin_ms
) : input(std::move(search)), done(std::move(callback)), timer(io) {
    cutoff = input->deadline - std::chrono::milliseconds(margin_ms);
    std::unordered_map<lab3::price_key, std::size_t> ids;

    for (const auto& route : input->routes) {
        std::vector<std::size_t> indices;
        for (const auto& flight : route.flights) {
            auto key = flight.key();
            auto found = ids.find(key);
            if (found == ids.end()) {
                std::size_t index = requests.size();
                ids.emplace(key, index);
                requests.push_back({std::move(key), {}});
                indices.push_back(index);
            } else {
                indices.push_back(found->second);
            }
        }
        route_requests.push_back(std::move(indices));
    }
    remaining = requests.size();
    timer.expires_at(cutoff);
}

lab3::answer SearchState::answer() const {
    std::vector<lab3::answer::route_result> results;
    for (std::size_t route = 0; route < input->routes.size(); ++route) {
        bool missing = false;
        bool no_seats = false;
        int price = 0;
        const auto& flights = input->routes[route].flights;

        for (std::size_t i = 0; i < flights.size(); ++i) {
            const auto& response = requests[route_requests[route][i]].result;
            if (!response.ok()) {
                missing = true;
                continue;
            }
            int value = response.price_of(flights[i].id);
            if (value < 0) {
                no_seats = true;
            } else {
                price += value;
            }
        }

        if (no_seats) {
            results.push_back(lab3::answer::route_result::no_seats());
        } else if (missing) {
            results.push_back(lab3::answer::route_result::unpriced());
        } else {
            results.push_back(lab3::answer::route_result::priced(price));
        }
    }
    return lab3::answer::of(*input, std::move(results));
}

Engine::Engine(
    lab3::kit& kit,
    std::string name,
    int capacity
)
    : kit_(kit), capacity_(capacity), name_(std::move(name)),
      margin_ms_(positive_option(kit, "margin", 10)), work_(asio::make_work_guard(io_)) {
    if (margin_ms_ >= 300) {
        throw std::invalid_argument("margin must be below 300 ms");
    }
    for (const auto& [name, limit] : kit.limits) {
        airline_ids_.emplace(name, airlines_.size());
        Airline airline;
        airline.name = name;
        airline.limit = limit;
        airlines_.push_back(std::move(airline));
    }
}

void Engine::start() {
    loop_ = std::thread([this] { io_.run(); });
}

void Engine::search(std::shared_ptr<const lab3::search> input, Done done) {
    asio::post(io_, [this, input = std::move(input), done = std::move(done)]() mutable {
        begin(std::move(input), std::move(done));
    });
}

void Engine::begin(std::shared_ptr<const lab3::search> input, Done done) {
    auto state = std::make_shared<SearchState>(io_, std::move(input), std::move(done), margin_ms_);
    searches_.emplace(state->input->id, state);
    ++search_count_;
    keys_ += state->requests.size();
    for (const auto& route : state->input->routes) {
        flights_ += route.flights.size();
    }

    if (state->requests.empty()) {
        finish(state);
        return;
    }
    for (std::size_t i = 0; i < state->requests.size(); ++i) {
        auto airline = airline_ids_.at(state->requests[i].key.airline);
        airlines_[airline].queue.push_back({state, i, airline, {}});
    }
    state->timer.async_wait([this, state](boost::system::error_code error) {
        if (!error) {
            expire(state);
            pump();
        }
    });
    pump();
}

void Engine::expire(const std::shared_ptr<SearchState>& state) {
    if (state->finished || state->expired) {
        return;
    }
    state->expired = true;
    state->stop.request_stop();
    if (state->active == 0) {
        finish(state);
    }
}

void Engine::pump() {
    while (!closing_ && (capacity_ == 0 || active_ < capacity_)) {
        bool launched = false;
        for (std::size_t i = 0; i < airlines_.size(); ++i) {
            auto index = next_airline_;
            next_airline_ = (next_airline_ + 1) % airlines_.size();
            auto& airline = airlines_[index];

            while (!airline.queue.empty()) {
                auto state = airline.queue.front().search;
                if (lab3::clock::now() >= state->cutoff) {
                    expire(state);
                }
                if (!state->expired && !state->finished) {
                    break;
                }
                ++airline.expired;
                airline.queue.pop_front();
            }
            if (airline.queue.empty() || airline.active >= airline.limit) {
                continue;
            }

            auto job = std::move(airline.queue.front());
            airline.queue.pop_front();
            job.started = lab3::clock::now();
            std::chrono::duration<double, std::milli> waiting = job.started - job.search->created;
            airline.queue_ms += waiting.count();
            ++airline.started;
            ++airline.active;
            ++active_;
            ++job.search->active;
            airline.peak = std::max(airline.peak, airline.active);
            peak_ = std::max(peak_, active_);
            launch(std::move(job));
            launched = true;
            break;
        }
        if (!launched) {
            break;
        }
    }
}

void Engine::complete(
    Job job,
    lab3::price_result result,
    int attempts,
    bool failed
) {
    auto& airline = airlines_[job.airline];
    std::chrono::duration<double, std::milli> service = lab3::clock::now() - job.started;
    airline.service_ms += service.count();
    --airline.active;
    --active_;
    attempts_ += attempts;
    errors_ += failed;

    auto state = job.search;
    state->requests[job.request].result = std::move(result);
    --state->active;
    --state->remaining;
    if (state->remaining == 0 || (state->expired && state->active == 0)) {
        finish(state);
    }
    pump();
}

void Engine::finish(const std::shared_ptr<SearchState>& state) {
    if (state->finished) {
        return;
    }
    state->finished = true;
    state->timer.cancel();
    searches_.erase(state->input->id);
    state->done(state->answer());
    if (closing_ && searches_.empty()) {
        work_.reset();
    }
}

void Engine::shutdown() {
    asio::post(io_, [this] {
        closing_ = true;
        std::vector<std::shared_ptr<SearchState>> states;
        for (const auto& [id, state] : searches_) {
            states.push_back(state);
        }
        for (const auto& state : states) {
            expire(state);
        }
        for (auto& airline : airlines_) {
            airline.expired += airline.queue.size();
            airline.queue.clear();
        }
        if (searches_.empty()) {
            work_.reset();
        }
    });
    loop_.join();
    print_metrics();
}

void Engine::print_metrics() const {
    std::chrono::duration<double> duration = lab3::clock::now() - started_;
    double service_ms = 0;
    double queue_ms = 0;
    std::uint64_t started = 0;
    std::uint64_t expired = 0;
    for (const auto& airline : airlines_) {
        service_ms += airline.service_ms;
        queue_ms += airline.queue_ms;
        started += airline.started;
        expired += airline.expired;
    }
    std::cerr << std::fixed << std::setprecision(3)
              << "METRICS {\"implementation\":\"" << name_ << "\",\"pool\":" << capacity_
              << ",\"seconds\":" << duration.count() << ",\"searches\":" << search_count_
              << ",\"keys\":" << keys_ << ",\"flights\":" << flights_
              << ",\"started\":" << started << ",\"attempts\":" << attempts_
              << ",\"expired_queue\":" << expired << ",\"peak_active\":" << peak_
              << ",\"service_ms\":" << service_ms << ",\"queue_ms\":" << queue_ms
              << ",\"transport_errors\":" << errors_ << ",\"airlines\":[";
    bool comma = false;
    for (const auto& airline : airlines_) {
        if (comma) {
            std::cerr << ',';
        }
        comma = true;
        std::cerr << "{\"name\":\"" << airline.name << "\",\"limit\":" << airline.limit
                  << ",\"peak\":" << airline.peak << ",\"started\":" << airline.started
                  << ",\"expired\":" << airline.expired << ",\"service_ms\":" << airline.service_ms
                  << ",\"queue_ms\":" << airline.queue_ms << '}';
    }
    std::cerr << "]}\n";
}

}
