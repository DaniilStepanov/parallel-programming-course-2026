#include "pricing_engine.hpp"

#include <exception>
#include <utility>

namespace pricing {

struct Outcome {
    lab3::price_result result;
    int attempts = 0;
};

class AsyncAggregator : public Engine {
public:
    explicit AsyncAggregator(lab3::kit& kit) : Engine(kit, "async", 0) {
        start();
    }

    ~AsyncAggregator() override {
        shutdown();
    }

private:
    asio::awaitable<Outcome> fetch(Job job) {
        co_await asio::this_coro::throw_if_cancelled(false);
        Outcome outcome;
        auto state = job.search;
        const auto& key = state->requests[job.request].key;

        while (!state->expired && lab3::clock::now() < state->cutoff) {
            ++outcome.attempts;
            outcome.result = co_await kit_.client.async_get(key, state->input->id);
            if (outcome.result.k != lab3::price_result::kind::err) {
                break;
            }
        }
        co_return outcome;
    }

    void launch(Job job) override {
        auto timer = std::make_shared<asio::steady_timer>(io_, job.search->cutoff);
        auto cancel = std::make_shared<asio::cancellation_signal>();
        timer->async_wait([cancel](boost::system::error_code error) {
            if (!error) {
                cancel->emit(asio::cancellation_type::terminal);
            }
        });
        asio::co_spawn(
            io_,
            fetch(job),
            asio::bind_cancellation_slot(
                cancel->slot(),
                [this, job, timer, cancel](std::exception_ptr error, Outcome outcome) {
                    timer->cancel();
                    complete(job, std::move(outcome.result), outcome.attempts, error != nullptr);
                }
            )
        );
    }
};

LAB3_REGISTER("async", AsyncAggregator);

}
