#include "route_search.hpp"

#include <chrono>
#include <thread>
#include <utility>

namespace routes {

// статически и равномерно раздаем куски потокам
Result search_parallel_static(
    const Timetable& timetable,
    int from,
    int to,
    int day,
    int threads,
    std::vector<WorkerStats>& stats
) {
    auto first_flights = timetable.departures(from, day * 1440, (day + 1) * 1440);
    std::vector<Result> results(threads);
    std::vector<std::thread> workers;
    workers.reserve(threads);
    stats.assign(threads, {});

    for (int worker = 0; worker < threads; ++worker) {
        auto begin = first_flights.size() * worker / threads;
        auto end = first_flights.size() * (worker + 1) / threads;
        auto part = first_flights.subspan(begin, end - begin);

        workers.emplace_back([&, worker, part] {
            auto start = std::chrono::steady_clock::now();
            auto result = search_range(timetable, from, to, part);
            double ms = std::chrono::duration<double, std::milli>(
                std::chrono::steady_clock::now() - start
            ).count();

            stats[worker] = {part.size(), result.count, ms};
            results[worker] = std::move(result);
        });
    }

    for (auto& worker : workers) {
        worker.join();
    }

    Result result;
    for (const auto& partial_result : results) {
        result.merge(partial_result);
    }
    return result;
}

}
