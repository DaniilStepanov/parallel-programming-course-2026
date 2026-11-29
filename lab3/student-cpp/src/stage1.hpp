#pragma once

#include <cstddef>
#include <cstdint>
#include <span>
#include <string>
#include <unordered_map>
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

struct worker_stats {
    std::size_t first_flights = 0;
    std::uint64_t routes = 0;
    double work_ms = 0.0;
};

bool better_route(const route& a, const route& b);

// объединяем результаты непересекающихся диапазонов первых рейсов
search_result merge_results(const search_result& left, const search_result& right);

schedule_index build_index(const lab3::schedule& timetable);

std::span<const int32_t> select_first_flights(const schedule_index& index, const query& request);

// first_ids содержит только первые рейсы из нужного аэропорта в нужный день
search_result search_range(const lab3::schedule& timetable, const schedule_index& index,
                           const query& request, std::span<const int32_t> first_ids);

search_result search_sequential(const lab3::schedule& timetable, const schedule_index& index,
                                const query& request);

search_result search_static(const lab3::schedule& timetable, const schedule_index& index,
                            const query& request, std::size_t thread_count,
                            std::vector<worker_stats>* stats = nullptr);
