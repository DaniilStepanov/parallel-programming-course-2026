#include <algorithm>
#include <chrono>
#include <stdexcept>
#include <utility>

#include "stage1_pool.hpp"

task_pool::task_pool(std::size_t thread_count) {
    if (thread_count == 0) {
        throw std::invalid_argument("thread count must be positive");
    }
    workers_.reserve(thread_count);
    try {
        for (std::size_t k = 0; k < thread_count; ++k) {
            workers_.emplace_back([this, k] { run(k); });
        }
    } catch (...) {
        // будим уже созданных работников перед раскруткой стека
        {
            std::lock_guard lock(mutex_);
            stopping_ = true;
        }
        ready_.notify_all();
        throw;
    }
}

task_pool::~task_pool() {
    {
        std::lock_guard lock(mutex_);
        stopping_ = true;
    }
    ready_.notify_all();
    for (auto& worker : workers_) {
        worker.join();
    }
}

std::future<search_result> task_pool::submit(std::function<search_result(std::size_t)> work) {
    task next(std::move(work));
    auto result = next.get_future();
    {
        std::lock_guard lock(mutex_);
        if (stopping_) {
            throw std::logic_error("cannot submit to a stopping pool");
        }
        tasks_.push(std::move(next));
    }
    ready_.notify_one();
    return result;
}

void task_pool::run(std::size_t worker_id) {
    while (true) {
        task next;
        {
            std::unique_lock lock(mutex_); // юник лок чтобы отпускать мутэх на время ожидания (wait)
            ready_.wait(lock, [this] { return stopping_ || !tasks_.empty(); });
            // при завершении сначала выполняем все уже принятые задачи
            if (stopping_ && tasks_.empty()) {
                return;
            }
            next = std::move(tasks_.front());
            tasks_.pop();
        }
        // задача выполняется после освобождения mutex очереди
        next(worker_id);
    }
}

search_result search_pool(const lab3::schedule& timetable, const schedule_index& index,
                          const query& request, task_pool& pool, std::size_t chunk_size,
                          std::vector<worker_stats>* stats) {
    if (chunk_size == 0) {
        throw std::invalid_argument("chunk size must be positive");
    }
    if (stats) {
        stats->clear();
    }
    const auto first_ids = select_first_flights(index, request);
    if (first_ids.empty()) {
        return {};
    }
    if (stats) {
        stats->assign(pool.size(), worker_stats{});
    }

    std::vector<std::future<search_result>> results;
    const auto task_count = first_ids.size() / chunk_size + (first_ids.size() % chunk_size != 0);
    // выделяем место до отправки задач, чтобы сохранение future не требовало перевыделения
    results.reserve(task_count);
    try {
        for (std::size_t offset = 0; offset < first_ids.size();) {
            const auto count = std::min(chunk_size, first_ids.size() - offset);
            const auto part = first_ids.subspan(offset, count);
            results.push_back(pool.submit([&timetable, &index, &request, part, stats](std::size_t worker_id) {
                const auto start = stats ? std::chrono::steady_clock::now()
                                         : std::chrono::steady_clock::time_point{};
                auto result = search_range(timetable, index, request, part);
                if (stats) {
                    const auto end = std::chrono::steady_clock::now();
                    // один работник последовательно накапливает статистику всех своих задач
                    auto& own = (*stats)[worker_id];
                    own.first_flights += part.size();
                    own.routes += result.count;
                    own.work_ms += std::chrono::duration<double, std::milli>(end - start).count();
                }
                return result;
            }));
            offset += count;
        }

        search_result result;
        for (auto& future : results) {
            result = merge_results(result, future.get());
        }
        return result;
    } catch (...) {
        // все задачи со ссылками на данные этого поиска должны закончиться до выхода
        for (auto& future : results) {
            if (future.valid()) {
                future.wait();
            }
        }
        throw;
    }
}
