#pragma once

#include <condition_variable>
#include <cstddef>
#include <functional>
#include <future>
#include <mutex>
#include <queue>
#include <thread>
#include <vector>

#include "stage1.hpp"

class task_pool {
public:
    explicit task_pool(std::size_t thread_count);
    ~task_pool();

    std::size_t size() const { return workers_.size(); }
    std::future<search_result> submit(std::function<search_result(std::size_t)> work);

private:
    using task = std::packaged_task<search_result(std::size_t)>;

    void run(std::size_t worker_id);

    std::mutex mutex_;
    std::condition_variable ready_;
    std::queue<task> tasks_;
    bool stopping_ = false;
    // потоки уничтожаются раньше очереди и средств синхронизации
    std::vector<std::jthread> workers_;
};

search_result search_pool(const lab3::schedule& timetable, const schedule_index& index,
                          const query& request, task_pool& pool, std::size_t chunk_size,
                          std::vector<worker_stats>* stats = nullptr);
