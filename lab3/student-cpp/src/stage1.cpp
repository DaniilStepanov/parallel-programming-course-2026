#include <algorithm>
#include <chrono>
#include <cstdint>
#include <exception>
#include <iostream>
#include <string>
#include <tuple>
#include <unordered_map>
#include <utility>
#include <vector>

#include "schedule.hpp"

struct route {
    int32_t price;
    int32_t duration;
    std::vector<int32_t> flight_ids;
};

// сравниваем сначала цену, затем время в пути и последовательность номеров рейсов
bool better_route(const route& a, const route& b) {
    return std::tie(a.price, a.duration, a.flight_ids)
         < std::tie(b.price, b.duration, b.flight_ids);
}

int main(int argc, char* argv[]) {
    if (argc != 2) {
        std::cerr << "Usage: " << argv[0] << " <schedule.bin>\n";
        return 1;
    }

    try {
        // Загружаем расписание один раз до обработки запросов
        const auto timetable = lab3::schedule::open(argv[1]);
        std::cout << "airports=" << timetable.n_airports
                  << " airlines=" << timetable.n_airlines
                  << " flights=" << timetable.n_flights << '\n';

        // flightId это номер записи в файле, начиная с нуля
        const auto first = timetable.get(0);
        std::cout << "flightId=" << first.id << ' '
                  << first.from << " -> " << first.to
                  << " day=" << first.day()
                  << " dep=" << first.dep << " arr=" << first.arr
                  << " price=" << first.base_price << '\n';
        // const auto second = timetable.get(1);
        // std::cout << "flightId=" << second.id << ' '
        //           << second.from << " -> " << second.to
        //           << " day=" << second.day()
        //           << " dep=" << second.dep << " arr=" << second.arr
        //           << " price=" << second.base_price << '\n';

        // Для каждого аэропорта храним номера вылетающих из него рейсов
        std::unordered_map<std::string, std::vector<int32_t>> departures;
        departures.reserve(timetable.n_airports);
        // сохраняем время вылета один раз, чтобы не собирать рейс при каждом сравнении
        std::vector<int32_t> departure_times(timetable.n_flights);
        for (int32_t id = 0; id < timetable.n_flights; ++id) {
            const auto flight = timetable.get(id);
            departure_times[id] = flight.dep;
            departures[flight.from].push_back(id);
        }

        // внутри каждого аэропорта упорядочиваем рейсы по времени вылета
        for (auto& [airport, ids] : departures) {
            std::sort(ids.begin(), ids.end(), [&departure_times](int32_t a, int32_t b) {
                const auto dep_a = departure_times[a];
                const auto dep_b = departure_times[b];
                if (dep_a != dep_b) {
                    return dep_a < dep_b;
                }
                return a < b;
            });
        }

        // группируем рейсы по назначению и отправлению, сохраняя порядок вылетов
        // с помощью двойной мапы [куда][откуда]<вектор номеров таких рейсов>
        std::unordered_map<std::string,
                           std::unordered_map<std::string, std::vector<int32_t>>> flights_to;
        flights_to.reserve(timetable.n_airports);
        for (const auto& [from, ids] : departures) {
            for (const auto id : ids) {
                const auto flight = timetable.get(id);
                flights_to[flight.to][from].push_back(id);
            }
        }

        std::cout << "indexed_airports=" << departures.size()
                  << " departures_from_DYX=" << departures.at("DYX").size() << '\n';

        const auto& dyx_ids = departures.at("DYX");
        for (std::size_t i = 0; i < dyx_ids.size() && i < 5; ++i) {
            const auto flight = timetable.get(dyx_ids[i]);
            std::cout << "DYX flightId=" << flight.id << " dep=" << flight.dep << '\n';
        }

        // для первого запроса выбираем вылеты из DYX в день 1
        const auto search_start = std::chrono::steady_clock::now();
        const auto& flights_to_cdg = flights_to.at("CDG");
        const int day = 1;
        const auto by_departure = [&departure_times](int32_t id, int32_t time) {
            return departure_times[id] < time;
        };
        const auto begin = std::lower_bound(dyx_ids.begin(), dyx_ids.end(), day * 1440, by_departure);
        const auto end = std::lower_bound(begin, dyx_ids.end(), (day + 1) * 1440, by_departure);
        std::cout << "DYX day=" << day << " first_flights=" << end - begin << '\n';

        // считаем все найденные маршруты, сохраняя только десять лучших
        std::uint64_t route_count = 0;
        std::uint64_t direct_count = 0;
        std::uint64_t one_stop_count = 0;
        std::vector<route> top_routes;
        top_routes.reserve(10);
        const auto add_route = [&route_count, &top_routes](route candidate) {
            ++route_count;
            if (top_routes.size() == 10) {
                if (!better_route(candidate, top_routes.back())) {
                    return;
                }
                top_routes.pop_back();
            }

            // поддерживаем порядок от лучшего маршрута к худшему
            const auto position = std::lower_bound(top_routes.begin(), top_routes.end(),
                                                   candidate, better_route);
            top_routes.insert(position, std::move(candidate));
        };

        for (auto it = begin; it != end; ++it) {
            const auto first_flight = timetable.get(*it);
            if (first_flight.to == "CDG") {
                add_route({first_flight.base_price, first_flight.arr - first_flight.dep,
                           {first_flight.id}});
                ++direct_count;
                continue;
            }
            // не возвращаемся в аэропорт отправления
            if (first_flight.to == "DYX") {
                continue;
            }

            const auto airport = departures.find(first_flight.to);
            if (airport == departures.end()) {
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
                if (second_flight.to == "CDG") {
                    add_route({first_flight.base_price + second_flight.base_price,
                               second_flight.arr - first_flight.dep,
                               {first_flight.id, second_flight.id}});
                    ++one_stop_count;
                    continue;
                }

                // аэропорт второй пересадки должен отличаться от уже посещённых
                if (second_flight.to == "DYX" || second_flight.to == first_flight.to) {
                    continue;
                }

                const auto second_airport = flights_to_cdg.find(second_flight.to);
                if (second_airport == flights_to_cdg.end()) {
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

        const auto search_end = std::chrono::steady_clock::now();
        std::cerr << "search_ms="
                  << std::chrono::duration_cast<std::chrono::milliseconds>(search_end - search_start).count()
                  << '\n';
        std::cout << "direct_count=" << direct_count
                  << " one_stop_count=" << one_stop_count
                  << " two_stop_count=" << route_count - direct_count - one_stop_count
                  << " routes_count=" << route_count << '\n';
        for (std::size_t i = 0; i < top_routes.size(); ++i) {
            const auto& result = top_routes[i];
            std::cout << "  " << result.price << ' ' << result.duration << ' ';
            for (std::size_t j = 0; j < result.flight_ids.size(); ++j) {
                if (j != 0) {
                    std::cout << '-';
                }
                std::cout << result.flight_ids[j];
            }
            std::cout << '\n';
        }

    } catch (const std::exception& error) {
        std::cerr << error.what() << '\n';
        return 1;
    }
}
