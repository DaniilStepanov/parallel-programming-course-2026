#include "route_search.hpp"

#include <algorithm>
#include <stdexcept>

#include "schedule.hpp"

namespace routes {

bool better(const Route& left, const Route& right) {
    if (left.price != right.price) {
        return left.price < right.price;
    }
    if (left.duration != right.duration) {
        return left.duration < right.duration;
    }
    return left.ids < right.ids;
}

void Result::add(const Route& route) {
    ++count;

    if (top.size() == 10 && !better(route, top.back())) {
        return;
    }

    // бинпоиском ищем, куда бы воткнуть очередную строку в топ-10
    auto position = std::lower_bound(top.begin(), top.end(), route, better);
    top.insert(position, route);
    if (top.size() > 10) {
        top.pop_back();
    }
}

void Result::merge(const Result& other) {
    count += other.count;
    top.insert(top.end(), other.top.begin(), other.top.end());
    std::sort(top.begin(), top.end(), better);
    if (top.size() > 10) {
        top.resize(10);
    }
}

Timetable::Timetable(const std::string& path) {
    auto source = lab3::schedule::open(path);
    int airport_count = source.n_airports;
    outgoing_.resize(airport_count);
    segments_.resize(airport_count);
    for (auto& destinations : segments_) {
        destinations.resize(airport_count);
    }
    flights_.reserve(source.n_flights);

    for (int id = 0; id < airport_count; ++id) {
        airports_.emplace(source.airport_code(id), id);
    }

    for (int id = 0; id < source.n_flights; ++id) {
        auto f = source.get(id);
        int from = airport_id(f.from);
        int to = airport_id(f.to);
        flights_.push_back({id, from, to, f.dep, f.arr, f.base_price});
        outgoing_[from].push_back(id);
        segments_[from][to].push_back(id);
    }

    auto by_departure = [this](int left, int right) {
        if (flights_[left].dep != flights_[right].dep) {
            return flights_[left].dep < flights_[right].dep;
        }
        return left < right;
    };

    for (auto& ids : outgoing_) {
        std::sort(ids.begin(), ids.end(), by_departure);
    }
    for (auto& destinations : segments_) {
        for (auto& ids : destinations) {
            std::sort(ids.begin(), ids.end(), by_departure);
        }
    }
}

int Timetable::airport_id(const std::string& code) const {
    auto it = airports_.find(code);
    if (it == airports_.end()) {
        throw std::invalid_argument("unknown airport: " + code);
    }
    return it->second;
}

const Flight& Timetable::flight(int id) const {
    return flights_[id];
}

std::span<const int> Timetable::window(
    const std::vector<int>& ids,
    int begin,
    int end
) const {
    auto by_time = [this](int id, int time) {
        return flights_[id].dep < time;
    };
    auto first = std::lower_bound(ids.begin(), ids.end(), begin, by_time);
    auto last = std::lower_bound(first, ids.end(), end, by_time);
    return {first, last};
}

std::span<const int> Timetable::departures(
    int from,
    int begin,
    int end
) const {
    return window(
        outgoing_[from],
        begin,
        end
    );
}

std::span<const int> Timetable::departures_to(
    int from,
    int to,
    int begin,
    int end
) const {
    return window(
        segments_[from][to],
        begin,
        end
    );
}

Result search(
    const Timetable& timetable,
    int from,
    int to,
    int day
) {
    return search_range(
        timetable,
        from,
        to,
        timetable.departures(from, day * 1440, (day + 1) * 1440)
    );
}

Result search_range(
    const Timetable& timetable,
    int from,
    int to,
    std::span<const int> first_flights
) {
    Result result;
    result.top.reserve(11);

    for (int first_id : first_flights) {
        const auto& first = timetable.flight(first_id);
        if (first.to == from) {
            continue;
        }
        if (first.to == to) {
            result.add({first.price, first.arr - first.dep, {first.id, -1, -1}, 1});
            continue;
        }

        for (int second_id : timetable.departures(
            first.to,
            first.arr + 60,
            first.arr + 361
        )) {
            const auto& second = timetable.flight(second_id);
            if (second.to == from || second.to == first.to) {
                continue;
            }
            std::int64_t price = static_cast<std::int64_t>(first.price) + second.price;
            if (second.to == to) {
                result.add({price, second.arr - first.dep, {first.id, second.id, -1}, 2});
                continue;
            }
            if (to == from) {
                continue;
            }

            for (int third_id : timetable.departures_to(
                second.to,
                to,
                second.arr + 60,
                second.arr + 361
            )) {
                const auto& third = timetable.flight(third_id);
                result.add({
                    price + third.price,
                    third.arr - first.dep,
                    {first.id, second.id, third.id},
                    3
                });
            }
        }
    }

    return result;
}

}
