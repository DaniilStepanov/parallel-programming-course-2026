#pragma once

#include <cstddef>
#include <unordered_map>
#include <utility>
#include <vector>

#include "aggregator.hpp"

namespace stage2 {

struct prepared_search {
    std::vector<lab3::price_key> keys;
    // route_keys[r][f] — номер ключа для рейса f маршрута r
    std::vector<std::vector<std::size_t>> route_keys;
};

inline prepared_search prepare_search(const lab3::search& request) {
    prepared_search result;
    std::unordered_map<lab3::price_key, std::size_t> key_indices;
    result.route_keys.resize(request.routes.size());

    for (std::size_t r = 0; r < request.routes.size(); ++r) {
        const auto& flights = request.routes[r].flights;
        auto& route_keys = result.route_keys[r];
        route_keys.reserve(flights.size());
        for (const auto& flight : flights) {
            // день берётся из вылета конкретного рейса, включая пересадки после полуночи
            const auto key = flight.key();
            const auto [it, inserted] = key_indices.try_emplace(key, result.keys.size());
            if (inserted) {
                result.keys.push_back(key);
            }
            route_keys.push_back(it->second);
        }
    }
    return result;
}

// replies[k] содержит ответ на keys[k], ответ по умолчанию означает отсутствие живых цен
inline lab3::answer build_answer(const lab3::search& request, const prepared_search& prepared,
                                const std::vector<lab3::price_result>& replies) {
    std::vector<lab3::answer::route_result> results;
    results.reserve(request.routes.size());

    for (std::size_t r = 0; r < request.routes.size(); ++r) {
        bool missing_answer = false;
        bool no_seats = false;
        int32_t total_price = 0;
        const auto& flights = request.routes[r].flights;
        for (std::size_t f = 0; f < flights.size(); ++f) {
            const auto& reply = replies[prepared.route_keys[r][f]];
            if (!reply.ok()) {
                // продолжаем проверять маршрут: на другом рейсе могло не быть мест
                missing_answer = true;
                continue;
            }
            const auto price = reply.price_of(flights[f].id);
            if (price < 0) {
                no_seats = true;
                break;
            }
            total_price += price;
        }

        if (no_seats) {
            results.push_back(lab3::answer::route_result::no_seats());
        } else if (missing_answer) {
            results.push_back(lab3::answer::route_result::unpriced());
        } else {
            results.push_back(lab3::answer::route_result::priced(total_price));
        }
    }
    return lab3::answer::of(request, std::move(results));
}

}  // namespace stage2
