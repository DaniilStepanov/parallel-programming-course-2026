#include <chrono>
#include <exception>
#include <fstream>
#include <iomanip>
#include <iostream>
#include <stdexcept>
#include <string>
#include <vector>

#include "route_search.hpp"

struct Options {
    std::string implementation = "seq";
    int threads = 1;
    int grain = 1;
    std::string stats_path;
};

struct Query {
    std::string from;
    std::string to;
    int day = 0;
};

int parse_positive(const std::string& value, const std::string& option) {
    if (value.empty() || value.find_first_not_of("0123456789") != std::string::npos) {
        throw std::invalid_argument(option + " must be a positive integer");
    }

    int number = std::stoi(value);
    if (number <= 0) {
        throw std::invalid_argument(option + " must be a positive integer");
    }
    return number;
}

void validate_options(const Options& options) {
    if (options.implementation != "seq"
        && options.implementation != "parallel-static"
        && options.implementation != "parallel-dynamic") {
        throw std::invalid_argument("unknown implementation: " + options.implementation);
    }

    if (options.implementation != "parallel-dynamic" && options.grain != 1) {
        throw std::invalid_argument("--grain is only supported by parallel-dynamic");
    }

    if (options.implementation == "seq") {
        if (options.threads != 1) {
            throw std::invalid_argument("seq requires one thread");
        }
        if (!options.stats_path.empty()) {
            throw std::invalid_argument("seq does not support --stats");
        }
    }
}

Options parse_options(int argc, char* argv[]) {
    Options options;
    for (int i = 3; i < argc; i += 2) {
        std::string option = argv[i];
        if (i + 1 == argc) {
            throw std::invalid_argument("missing value for " + option);
        }
        std::string value = argv[i + 1];

        if (option == "--impl") {
            options.implementation = value;
        } else if (option == "--threads") {
            options.threads = parse_positive(value, option);
        } else if (option == "--grain") {
            options.grain = parse_positive(value, option);
        } else if (option == "--stats") {
            options.stats_path = value;
        } else {
            throw std::invalid_argument("unknown option: " + option);
        }
    }

    validate_options(options);
    return options;
}

std::vector<Query> read_queries(const std::string& path) {
    std::ifstream file(path);
    if (!file.is_open()) {
        throw std::runtime_error("cannot open queries: " + path);
    }

    std::vector<Query> queries;
    while (true) {
        Query query;
        file >> query.from;
        if (file.fail()) {
            if (file.eof() && !file.bad()) {
                break;
            }
            throw std::runtime_error("cannot read queries: " + path);
        }

        file >> query.to;
        file >> query.day;
        if (file.fail()) {
            throw std::runtime_error("invalid query: expected FROM TO DAY");
        }
        if (query.day < 0 || query.day > 6) {
            throw std::runtime_error("query day must be between 0 and 6");
        }
        queries.push_back(query);
    }
    return queries;
}

void open_stats(std::ofstream& file, const std::string& path) {
    if (path.empty()) {
        return;
    }

    file.open(path);
    if (!file.is_open()) {
        throw std::runtime_error("cannot open stats: " + path);
    }
    file << "query,worker,first_flights,routes,ms\n";
}

void print_route(const routes::Route& route) {
    std::cout << "  " << route.price << ' ' << route.duration << ' ';
    for (int i = 0; i < route.size; ++i) {
        if (i != 0) {
            std::cout << '-';
        }
        std::cout << route.ids[i];
    }
    std::cout << '\n';
}

void print_result(
    int number,
    const Query& query,
    const routes::Result& result,
    double ms
) {
    std::cout << 'Q' << number << ' ' << query.from << ' ' << query.to << ' ' << query.day
              << " count=" << result.count
              << " ms=" << std::fixed << std::setprecision(3) << ms << '\n';

    for (const auto& route : result.top) {
        print_route(route);
    }
}

void write_stats(
    std::ofstream& file,
    int number,
    const std::vector<routes::WorkerStats>& stats
) {
    if (!file.is_open()) {
        return;
    }

    for (std::size_t worker = 0; worker < stats.size(); ++worker) {
        const auto& row = stats[worker];
        file << 'Q' << number << ',' << worker << ',' << row.first_flights
             << ',' << row.routes << ',' << std::fixed << std::setprecision(3)
             << row.ms << '\n';
    }
    if (file.fail()) {
        throw std::runtime_error("cannot write worker stats");
    }
}

void run_query(
    const routes::Timetable& timetable,
    const Query& query,
    int number,
    const Options& options,
    std::ofstream& stats_file
) {
    int from = timetable.airport_id(query.from);
    int to = timetable.airport_id(query.to);
    routes::Result result;
    std::vector<routes::WorkerStats> stats;

    auto start = std::chrono::steady_clock::now();
    if (options.implementation == "seq") {
        result = routes::search(timetable, from, to, query.day);
    } else if (options.implementation == "parallel-static") {
        result = routes::search_parallel_static(
            timetable,
            from,
            to,
            query.day,
            options.threads,
            stats
        );
    } else {
        result = routes::search_parallel_dynamic(
            timetable,
            from,
            to,
            query.day,
            options.threads,
            options.grain,
            stats
        );
    }
    auto finish = std::chrono::steady_clock::now();
    std::chrono::duration<double, std::milli> elapsed = finish - start;

    print_result(number, query, result, elapsed.count());
    write_stats(
        stats_file,
        number,
        stats
    );
}

int main(int argc, char* argv[]) {
    if (argc < 3) {
        std::cerr << "Usage: routes <schedule.bin> <queries.txt>"
                     " [--impl seq|parallel-static|parallel-dynamic]"
                     " [--threads N] [--grain N] [--stats file.csv]\n";
        return 1;
    }

    try {
        auto options = parse_options(argc, argv);
        auto queries = read_queries(argv[2]);
        routes::Timetable timetable(argv[1]);
        std::ofstream stats_file;
        open_stats(stats_file, options.stats_path);

        int number = 1;
        for (const auto& query : queries) {
            run_query(
                timetable,
                query,
                number,
                options,
                stats_file
            );
            ++number;
        }
    } catch (const std::exception& error) {
        std::cerr << error.what() << '\n';
        return 1;
    }
}
