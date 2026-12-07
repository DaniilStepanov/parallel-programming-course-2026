#include <exception>
#include <iostream>

#include "schedule.hpp"

int main(int argc, char* argv[]) {
    if (argc != 2) {
        std::cerr << "Usage: inspect <schedule.bin>\n";
        return 1;
    }

    try {
        auto schedule = lab3::schedule::open(argv[1]);
        std::cout << "airports=" << schedule.n_airports
                  << " airlines=" << schedule.n_airlines
                  << " flights=" << schedule.n_flights << '\n';

        for (int id : {1406231, 5301638, 8531574}) {
            auto flight = schedule.get(id);
            std::cout << "id=" << flight.id << ' '
                      << flight.from << " -> " << flight.to
                      << " day=" << flight.day()
                      << " dep=" << flight.dep
                      << " arr=" << flight.arr
                      << " price=" << flight.base_price << '\n';
        }
    } catch (const std::exception& error) {
        std::cerr << error.what() << '\n';
        return 1;
    }
}
