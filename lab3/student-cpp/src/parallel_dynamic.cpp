#include "route_search.hpp"

#include <algorithm>
#include <atomic>
#include <chrono>
#include <thread>
#include <utility>

namespace routes {

// динамически "раздаем" куски потокам. Поток доработал - атомарно прибавил счетчик на grain, забрав grain значений на обработку.
Result search_parallel_dynamic(
    const Timetable& timetable,
    int from,
    int to,
    int day,
    int threads,
    int grain,
    std::vector<WorkerStats>& stats
) {
    auto first_flights = timetable.departures(from, day * 1440, (day + 1) * 1440);
    std::atomic<std::size_t> next = 0;
    std::vector<Result> results(threads);
    std::vector<std::thread> workers;
    workers.reserve(threads);
    stats.assign(threads, {});

    for (int worker = 0; worker < threads; ++worker) {
        workers.emplace_back([&, worker] {
            auto start = std::chrono::steady_clock::now();
            Result result;
            std::size_t processed = 0;

            while (true) {
                auto begin = next.fetch_add(grain);
                if (begin >= first_flights.size()) {
                    break;
                }

                auto end = std::min(begin + grain, first_flights.size());
                auto part = first_flights.subspan(begin, end - begin);
                auto partial_result = search_range(timetable, from, to, part);
                result.merge(partial_result);
                processed += part.size();
            }

            auto finish = std::chrono::steady_clock::now();
            std::chrono::duration<double, std::milli> elapsed = finish - start;
            stats[worker] = {processed, result.count, elapsed.count()};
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
