#include <algorithm>
#include <span>

#include "stage1.hpp"

search_result search_sequential(const lab3::schedule& timetable, const schedule_index& index, const query& request) {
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

