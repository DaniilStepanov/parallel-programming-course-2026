#include "pricing_engine.hpp"

#include <chrono>
#include <exception>
#include <utility>

namespace pricing {

class BlockingAggregator : public Engine {
public:
    explicit BlockingAggregator(lab3::kit& kit)
        : Engine(kit, "blocking", positive_option(kit, "pool", 128)), pool_(capacity_) {
        start();
    }

    ~BlockingAggregator() override {
        shutdown();
        pool_.join();
    }

private:
    void launch(Job job) override {
        asio::post(pool_, [this, job] {
            lab3::price_result result;
            int attempts = 0;
            bool failed = false;
            auto state = job.search;
            const auto& key = state->requests[job.request].key;

            try {
                while (!state->stop.stop_requested() && lab3::clock::now() < state->cutoff) {
                    auto remaining = state->cutoff - lab3::clock::now();
                    ++attempts;
                    result = kit_.client.get(
                        key,
                        state->input->id,
                        std::chrono::duration_cast<std::chrono::nanoseconds>(remaining),
                        state->stop.get_token()
                    );
                    if (result.k != lab3::price_result::kind::err) {
                        break;
                    }
                }
            } catch (const std::exception&) {
                failed = true;
            }

            asio::post(io_, [this, job, result = std::move(result), attempts, failed]() mutable {
                complete(job, std::move(result), attempts, failed);
            });
        });
    }

    asio::thread_pool pool_;
};

LAB3_REGISTER("blocking", BlockingAggregator);

}
