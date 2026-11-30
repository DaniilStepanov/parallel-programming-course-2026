#include <chrono>
#include <cstddef>
#include <exception>
#include <fstream>
#include <iostream>
#include <memory>
#include <stdexcept>
#include <string>
#include <vector>

#include "stage1.hpp"
#include "stage1_pool.hpp"

int main(int argc, char* argv[]) {
    if (argc < 3) {
        std::cerr << "Usage: " << argv[0]
                  << " <schedule.bin> <queries.txt> [--impl seq|static|pool]"
                  << " [--threads N] [--chunk N] [--stats]\n";
        return 1;
    }

    try {
        std::string implementation = "seq";
        std::size_t thread_count = 1;
        std::size_t chunk_size = 1;
        bool show_stats = false;
        for (int i = 3; i < argc; ++i) {
            const std::string option = argv[i];
            if (option == "--stats") {
                show_stats = true;
            } else if (option == "--impl" && i + 1 < argc) {
                implementation = argv[++i];
            } else if ((option == "--threads" || option == "--chunk") && i + 1 < argc) {
                const std::string value = argv[++i];
                std::size_t parsed = 0;
                const int count = std::stoi(value, &parsed);
                if (parsed != value.size() || count <= 0) {
                    throw std::invalid_argument(option + " must be a positive integer");
                }
                if (option == "--threads") {
                    thread_count = static_cast<std::size_t>(count);
                } else {
                    chunk_size = static_cast<std::size_t>(count);
                }
            } else {
                throw std::invalid_argument("unknown or incomplete option: " + option);
            }
        }
        if (implementation != "seq" && implementation != "static" && implementation != "pool") {
            throw std::invalid_argument("unknown implementation: " + implementation);
        }

        std::ifstream input(argv[2]);
        if (!input) {
            throw std::runtime_error("cannot open " + std::string(argv[2]));
        }
        std::vector<query> queries;
        query request;
        while (input >> request.from) {
            if (!(input >> request.to >> request.day) || request.day < 0 || request.day > 6) {
                throw std::runtime_error("invalid query in " + std::string(argv[2]));
            }
            queries.push_back(request);
        }
        if (!input.eof()) {
            throw std::runtime_error("cannot read " + std::string(argv[2]));
        }

        // загружаем расписание и строим общие индексы один раз для всех запросов
        const auto timetable = lab3::schedule::open(argv[1]);
        const auto index = build_index(timetable);

        // пул создаём один раз и используем для всех последовательных запросов
        std::unique_ptr<task_pool> pool;
        if (implementation == "pool") {
            pool = std::make_unique<task_pool>(thread_count);
        }

        double total_search_ms = 0.0;
        for (std::size_t i = 0; i < queries.size(); ++i) {
            const auto& current = queries[i];
            std::vector<worker_stats> stats;
            // измеряем только поиск одного запроса, без индексов и вывода
            const auto search_start = std::chrono::steady_clock::now();
            search_result result;
            if (implementation == "seq") {
                result = search_sequential(timetable, index, current);
            } else if (implementation == "static") {
                result = search_static(timetable, index, current, thread_count, show_stats ? &stats : nullptr);
            } else {
                result = search_pool(timetable, index, current, *pool, chunk_size, show_stats ? &stats : nullptr);
            }
            const auto search_end = std::chrono::steady_clock::now();

            const auto ms = std::chrono::duration<double, std::milli>(search_end - search_start).count();
            total_search_ms += ms;
            if (show_stats && implementation == "seq") {
                // в последовательном режиме всю работу выполняет главный поток
                stats.push_back({select_first_flights(index, current).size(), result.count, ms});
            }

            std::cout << 'Q' << i + 1 << ' ' << current.from << ' ' << current.to << ' '
                      << current.day << " count=" << result.count << " ms=" << ms << '\n';
            for (std::size_t j = 0; j < result.top_routes.size(); ++j) {
                const auto& best = result.top_routes[j];
                std::cout << "  " << best.price << ' ' << best.duration << ' ';
                for (std::size_t k = 0; k < best.flight_ids.size(); ++k) {
                    if (k != 0) {
                        std::cout << '-';
                    }
                    std::cout << best.flight_ids[k];
                }
                std::cout << '\n';
            }
            std::cout.flush();
            for (std::size_t k = 0; k < stats.size(); ++k) {
                std::cerr << "worker_stats Q" << i + 1 << " worker=" << k
                          << " first_flights=" << stats[k].first_flights
                          << " routes=" << stats[k].routes
                          << " work_ms=" << stats[k].work_ms << '\n';
            }
        }
        std::cerr << "total_search_ms=" << total_search_ms << '\n';
    } catch (const std::exception& error) {
        std::cerr << error.what() << '\n';
        return 1;
    }
}
