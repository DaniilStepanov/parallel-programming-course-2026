#include <chrono>
#include <exception>
#include <stdexcept>
#include <thread>
#include <vector>

#include "stage1.hpp"

search_result search_static(const lab3::schedule& timetable, const schedule_index& index,
                            const query& request, std::size_t thread_count,
                            std::vector<worker_stats>* stats) {
    if (thread_count == 0) {
        throw std::invalid_argument("thread count must be positive");
    }
    if (stats) {
        stats->clear();
    }
    const auto first_ids = select_first_flights(index, request);
    if (first_ids.empty()) {
        return {};
    }
    if (stats) {
        stats->assign(thread_count, worker_stats{});
    }

    // каждый поток записывает только в свой элемент, размеры векторов не меняются
    std::vector<search_result> partials(thread_count);
    std::vector<std::exception_ptr> errors(thread_count);
    std::vector<std::jthread> workers;
    workers.reserve(thread_count);
    for (std::size_t k = 0; k < thread_count; ++k) {
        const auto begin = k * first_ids.size() / thread_count;
        const auto end = (k + 1) * first_ids.size() / thread_count;
        const auto part = first_ids.subspan(begin, end - begin);
        // номер потока и его диапазон копируем в лямбду
        workers.emplace_back([&, k, part, stats] {
            try {
                const auto start = stats ? std::chrono::steady_clock::now()
                                         : std::chrono::steady_clock::time_point{};
                partials[k] = search_range(timetable, index, request, part);
                if (stats) {
                    const auto end = std::chrono::steady_clock::now();
                    // время обработки своего диапазона, без ожидания других потоков
                    (*stats)[k] = {part.size(), partials[k].count,
                                  std::chrono::duration<double, std::milli>(end - start).count()};
                }
            } catch (...) {
                errors[k] = std::current_exception();
            }
        });
    }

    for (auto& worker : workers) {
        worker.join(); // джойним чтобы дождаться окончания всех потоков
    }

    // после join результаты готовы и доступны вызывающему потоку
    search_result result;
    for (std::size_t k = 0; k < thread_count; ++k) {
        if (errors[k]) {
            std::rethrow_exception(errors[k]);
        }
        result = merge_results(result, partials[k]);
    }
    return result;
}
