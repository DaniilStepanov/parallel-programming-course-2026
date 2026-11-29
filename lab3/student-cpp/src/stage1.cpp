#include <chrono>
#include <cstddef>
#include <exception>
#include <fstream>
#include <iostream>
#include <stdexcept>
#include <string>
#include <vector>

#include "stage1.hpp"

int main(int argc, char* argv[]) {
    if (argc != 3) {
        std::cerr << "Usage: " << argv[0] << " <schedule.bin> <queries.txt>\n";
        return 1;
    }

    try {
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

        double total_search_ms = 0.0;
        for (std::size_t i = 0; i < queries.size(); ++i) {
            const auto& current = queries[i];
            // измеряем только поиск одного запроса, без индексов и вывода
            const auto search_start = std::chrono::steady_clock::now();
            const auto result = search_sequential(timetable, index, current);
            const auto search_end = std::chrono::steady_clock::now();

            const auto ms = std::chrono::duration<double, std::milli>(search_end - search_start).count();
            total_search_ms += ms;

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
        }
        std::cerr << "total_search_ms=" << total_search_ms << '\n';
    } catch (const std::exception& error) {
        std::cerr << error.what() << '\n';
        return 1;
    }
}
