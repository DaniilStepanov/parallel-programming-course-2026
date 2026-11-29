#include <exception>
#include <stdexcept>
#include <thread>
#include <vector>

#include "stage1.hpp"

search_result search_static(const lab3::schedule& timetable, const schedule_index& index,
                            const query& request, std::size_t thread_count) {
    if (thread_count == 0) {
        throw std::invalid_argument("thread count must be positive");
    }
    const auto first_ids = select_first_flights(index, request);
    if (first_ids.empty()) {
        return {};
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
        workers.emplace_back([&, k, part] {
            try {
                partials[k] = search_range(timetable, index, request, part);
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
