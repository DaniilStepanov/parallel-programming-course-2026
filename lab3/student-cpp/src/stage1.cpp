#include <algorithm>
#include <chrono>
#include <cstdint>
#include <exception>
#include <fstream>
#include <iostream>
#include <span>
#include <stdexcept>
#include <string>
#include <tuple>
#include <unordered_map>
#include <utility>
#include <vector>

#include "schedule.hpp"

using airport_index = std::unordered_map<std::string, std::vector<int32_t>>;

struct schedule_index {
    airport_index departures;
    std::vector<int32_t> departure_times;
    std::unordered_map<std::string, airport_index> flights_to;
};

struct query {
    std::string from;
    std::string to;
    int day;
};

struct route {
    int32_t price;
    int32_t duration;
    std::vector<int32_t> flight_ids;
};

struct search_result {
    std::uint64_t count = 0;
    std::vector<route> top_routes;
};

// сравниваем сначала цену, затем время в пути и последовательность номеров рейсов
bool better_route(const route& a, const route& b) {
    return std::tie(a.price, a.duration, a.flight_ids)
         < std::tie(b.price, b.duration, b.flight_ids);
}

schedule_index build_index(const lab3::schedule& timetable) {
    schedule_index index;
    // для каждого аэропорта храним номера вылетающих из него рейсов
    index.departures.reserve(timetable.n_airports);
    // сохраняем время вылета один раз, чтобы не собирать рейс при каждом сравнении
    index.departure_times.resize(timetable.n_flights);
    for (int32_t id = 0; id < timetable.n_flights; ++id) {
        const auto flight = timetable.get(id);
        index.departure_times[id] = flight.dep;
        index.departures[flight.from].push_back(id);
    }

    // внутри каждого аэропорта упорядочиваем рейсы по времени вылета
    for (auto& [airport, ids] : index.departures) {
        std::sort(ids.begin(), ids.end(), [&index](int32_t a, int32_t b) {
            const auto dep_a = index.departure_times[a];
            const auto dep_b = index.departure_times[b];
            if (dep_a != dep_b) {
                return dep_a < dep_b;
            }
            return a < b;
        });
    }

    // группируем рейсы по назначению и отправлению, сохраняя порядок вылетов
    // с помощью двойной мапы [куда][откуда]<вектор номеров таких рейсов>
    index.flights_to.reserve(timetable.n_airports);
    for (const auto& [from, ids] : index.departures) {
        for (const auto id : ids) {
            const auto flight = timetable.get(id);
            index.flights_to[flight.to][from].push_back(id);
        }
    }
    return index;
}

// first_ids содержит только первые рейсы из нужного аэропорта в нужный день
search_result search_range(const lab3::schedule& timetable, const schedule_index& index,
                           const query& request, std::span<const int32_t> first_ids) {
    search_result result;
    const auto target = index.flights_to.find(request.to);
    if (target == index.flights_to.end() || request.from == request.to) {
        return result;
    }
    const auto& flights_to_target = target->second;
    const auto by_departure = [&index](int32_t id, int32_t time) {
        return index.departure_times[id] < time;
    };

    // считаем все найденные маршруты, сохраняя только десять лучших
    result.top_routes.reserve(10);
    const auto add_route = [&result](route candidate) {
        ++result.count;
        if (result.top_routes.size() == 10) {
            if (!better_route(candidate, result.top_routes.back())) {
                return;
            }
            result.top_routes.pop_back();
        }

        // поддерживаем порядок от лучшего маршрута к худшему
        const auto position = std::lower_bound(result.top_routes.begin(), result.top_routes.end(),
                                               candidate, better_route);
        result.top_routes.insert(position, std::move(candidate));
    };

    // каждый вызов обрабатывает только свой диапазон и изменяет только свой result
    for (const auto id : first_ids) {
        const auto first_flight = timetable.get(id);
        if (first_flight.to == request.to) {
            add_route({first_flight.base_price, first_flight.arr - first_flight.dep,
                       {first_flight.id}});
            continue;
        }
        // не возвращаемся в аэропорт отправления
        if (first_flight.to == request.from) {
            continue;
        }

        const auto airport = index.departures.find(first_flight.to);
        if (airport == index.departures.end()) {
            continue;
        }
        const auto& next_ids = airport->second;

        // ожидание от 60 до 360 минут включительно: правая граница 361 не входит
        const auto next_begin = std::lower_bound(next_ids.begin(), next_ids.end(),
                                                 first_flight.arr + 60, by_departure);
        const auto next_end = std::lower_bound(next_begin, next_ids.end(),
                                               first_flight.arr + 361, by_departure);
        for (auto next = next_begin; next != next_end; ++next) {
            const auto second_flight = timetable.get(*next);
            if (second_flight.to == request.to) {
                add_route({first_flight.base_price + second_flight.base_price,
                           second_flight.arr - first_flight.dep,
                           {first_flight.id, second_flight.id}});
                continue;
            }

            // аэропорт второй пересадки должен отличаться от уже посещённых
            if (second_flight.to == request.from || second_flight.to == first_flight.to) {
                continue;
            }

            const auto second_airport = flights_to_target.find(second_flight.to);
            if (second_airport == flights_to_target.end()) {
                continue;
            }
            const auto& third_ids = second_airport->second;
            const auto third_begin = std::lower_bound(third_ids.begin(), third_ids.end(),
                                                      second_flight.arr + 60, by_departure);
            const auto third_end = std::lower_bound(third_begin, third_ids.end(),
                                                    second_flight.arr + 361, by_departure);
            for (auto third = third_begin; third != third_end; ++third) {
                const auto third_flight = timetable.get(*third);
                add_route({first_flight.base_price + second_flight.base_price
                               + third_flight.base_price,
                           third_flight.arr - first_flight.dep,
                           {first_flight.id, second_flight.id, third_flight.id}});
            }
        }
    }
    return result;
}

search_result search(const lab3::schedule& timetable, const schedule_index& index, const query& request) {
    const auto source = index.departures.find(request.from);
    if (source == index.departures.end() || request.from == request.to) {
        return {};
    }
    const auto& first_ids = source->second;
    const auto by_departure = [&index](int32_t id, int32_t time) {
        return index.departure_times[id] < time;
    };
    const auto begin = std::lower_bound(first_ids.begin(), first_ids.end(),
                                       request.day * 1440, by_departure);
    const auto end = std::lower_bound(begin, first_ids.end(),
                                     (request.day + 1) * 1440, by_departure);

    // пока последовательно обрабатываем весь диапазон подходящих первых рейсов
    return search_range(timetable, index, request, std::span<const int32_t>(begin, end));
}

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
            const auto result = search(timetable, index, current);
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
