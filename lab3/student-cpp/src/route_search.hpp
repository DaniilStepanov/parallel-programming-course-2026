#pragma once

#include <array>
#include <cstdint>
#include <span>
#include <string>
#include <unordered_map>
#include <vector>

namespace routes {

struct Flight {
    int id;
    int from;
    int to;
    int dep;
    int arr;
    int price;
};

struct Route {
    std::int64_t price = 0;
    int duration = 0;
    std::array<int, 3> ids = {-1, -1, -1};
    int size = 0;
};

bool better(const Route& left, const Route& right);

struct Result {
    // кол-во всех подходящих маршрутов
    std::uint64_t count = 0;
    // топ-10, сортирован
    std::vector<Route> top;

    // добавление подходящего маршрута в результат, актуализация топ-10
    void add(const Route& route);
    void merge(const Result& other);
};

struct WorkerStats {
    std::size_t first_flights = 0;
    std::uint64_t routes = 0;
    double ms = 0;
};

class Timetable {
public:
    explicit Timetable(const std::string& path);

    // ABC -> 123
    int airport_id(const std::string& code) const;
    // ссылка на рейс по id
    const Flight& flight(int id) const;
    // номера рейсов из from, в интервале [begin; end)
    std::span<const int> departures(
        int from,
        int begin,
        int end
    ) const;

    // номера рейсов из from в to, в интервале [begin; end)
    std::span<const int> departures_to(
        int from,
        int to,
        int begin,
        int end
    ) const;

private:
    // срез списка рейсов, где все рейсы не раньше begin и до end
    std::span<const int> window(
        const std::vector<int>& ids,
        int begin,
        int end
    ) const;

    // рейсы
    std::vector<Flight> flights_;
    // аэропорты
    std::unordered_map<std::string, int> airports_;
    // аэропорт - исходящие рейсы
    std::vector<std::vector<int>> outgoing_;
    // (from, to) - номера рейсов между аэропортами. Индекс можно было бы представить как from * airport_count + to.
    std::vector<std::vector<std::vector<int>>> segments_;
};

Result search(
    const Timetable& timetable,
    int from,
    int to,
    int day
);

Result search_range(
    const Timetable& timetable,
    int from,
    int to,
    std::span<const int> first_flights
);

Result search_parallel_static(
    const Timetable& timetable,
    int from,
    int to,
    int day,
    int threads,
    std::vector<WorkerStats>& stats
);

Result search_parallel_dynamic(
    const Timetable& timetable,
    int from,
    int to,
    int day,
    int threads,
    int grain,
    std::vector<WorkerStats>& stats
);

}
