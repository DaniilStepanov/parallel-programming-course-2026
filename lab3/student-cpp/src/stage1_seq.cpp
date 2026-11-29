#include "stage1.hpp"

search_result search_sequential(const lab3::schedule& timetable, const schedule_index& index, const query& request) {
    // последовательно обрабатываем весь диапазон подходящих первых рейсов
    return search_range(timetable, index, request, select_first_flights(index, request));
}

