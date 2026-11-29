#include <algorithm>
#include <iterator>
#include <tuple>
#include <utility>

#include "stage1.hpp"

// сравниваем сначала цену, затем время в пути и последовательность номеров рейсов
bool better_route(const route& a, const route& b) {
    return std::tie(a.price, a.duration, a.flight_ids)
         < std::tie(b.price, b.duration, b.flight_ids);
}

search_result merge_results(const search_result& left, const search_result& right) {
    search_result result;
    result.count = left.count + right.count;

    // оба локальных top-10 уже отсортированы от лучшего маршрута к худшему
    result.top_routes.reserve(left.top_routes.size() + right.top_routes.size());
    std::merge(left.top_routes.begin(), left.top_routes.end(),
               right.top_routes.begin(), right.top_routes.end(),
               std::back_inserter(result.top_routes), better_route);
    if (result.top_routes.size() > 10) {
        result.top_routes.resize(10);
    }
    return result;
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

std::span<const int32_t> select_first_flights(const schedule_index& index, const query& request) {
    const auto source = index.departures.find(request.from);
    if (source == index.departures.end() || request.from == request.to) {
        return {};
    }
    const auto& ids = source->second;
    const auto by_departure = [&index](int32_t id, int32_t time) {
        return index.departure_times[id] < time;
    };
    const auto begin = std::lower_bound(ids.begin(), ids.end(), request.day * 1440, by_departure);
    const auto end = std::lower_bound(begin, ids.end(), (request.day + 1) * 1440, by_departure);
    return std::span<const int32_t>(begin, end);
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
