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
