#include <chrono>
#include <filesystem>
#include <fstream>
#include <iomanip>
#include <iostream>
#include <stdexcept>
#include <string>
#include <vector>

#include "route_search.hpp"

struct Settings {
    int cpus;
    int warmup;
    int repeats;
};

struct Query {
    int number;
    int from;
    int to;
    int day;
    routes::Result reference;
};

struct Experiment {
    std::string kind;
    std::string implementation;
    int threads;
    int grain;
};

struct Measurement {
    routes::Result result;
    std::vector<routes::WorkerStats> stats;
    double ms;
};

int positive_number(const std::string& text) {
    std::size_t end = 0;
    int value = std::stoi(text, &end);
    if (end != text.size() || value <= 0) {
        throw std::invalid_argument("expected a positive integer");
    }
    return value;
}

std::vector<Query> read_queries(
    const routes::Timetable& timetable,
    const std::string& path
) {
    std::ifstream file(path);
    if (!file.is_open()) {
        throw std::runtime_error("cannot open queries: " + path);
    }

    std::vector<Query> selected;
    for (int number = 1; number <= 20; ++number) {
        std::string from, to;
        int day;
        file >> from;
        file >> to;
        file >> day;
        if (file.fail() || day < 0 || day > 6) {
            throw std::runtime_error("invalid query file");
        }
        if (number == 1 || number == 2 || number == 6 || number == 11) {
            selected.push_back({
                number,
                timetable.airport_id(from),
                timetable.airport_id(to),
                day,
                {}
            });
        }
    }

    for (auto& query : selected) {
        query.reference = routes::search(timetable, query.from, query.to, query.day);
    }
    return selected;
}

void check_result(const routes::Result& result, const routes::Result& reference) {
    if (result.count != reference.count || result.top.size() != reference.top.size()) {
        throw std::runtime_error("benchmark result differs from sequential search");
    }
    for (std::size_t i = 0; i < result.top.size(); ++i) {
        const auto& actual = result.top[i];
        const auto& expected = reference.top[i];
        if (routes::better(actual, expected) || routes::better(expected, actual)
            || actual.size != expected.size) {
            throw std::runtime_error("benchmark top-10 differs from sequential search");
        }
    }
}

Measurement measure(
    const routes::Timetable& timetable,
    const Query& query,
    const Experiment& experiment
) {
    Measurement measurement;
    auto start = std::chrono::steady_clock::now();
    if (experiment.implementation == "seq") {
        measurement.result = routes::search(timetable, query.from, query.to, query.day);
    } else if (experiment.implementation == "parallel-static") {
        measurement.result = routes::search_parallel_static(
            timetable,
            query.from,
            query.to,
            query.day,
            experiment.threads,
            measurement.stats
        );
    } else {
        measurement.result = routes::search_parallel_dynamic(
            timetable,
            query.from,
            query.to,
            query.day,
            experiment.threads,
            experiment.grain,
            measurement.stats
        );
    }
    auto finish = std::chrono::steady_clock::now();
    std::chrono::duration<double, std::milli> elapsed = finish - start;
    measurement.ms = elapsed.count();
    check_result(measurement.result, query.reference);
    return measurement;
}

void write_measurement(
    std::ostream& times,
    std::ostream& workers,
    const Query& query,
    const Experiment& experiment,
    const Measurement& measurement,
    int repeat
) {
    std::string prefix = experiment.kind + ",Q" + std::to_string(query.number)
        + "," + experiment.implementation + "," + std::to_string(experiment.threads)
        + "," + std::to_string(experiment.grain) + "," + std::to_string(repeat);

    times << prefix << ',' << measurement.ms << ',' << measurement.result.count << '\n';
    for (std::size_t worker = 0; worker < measurement.stats.size(); ++worker) {
        const auto& row = measurement.stats[worker];
        workers << prefix << ',' << worker << ',' << row.first_flights
                << ',' << row.routes << ',' << row.ms << '\n';
    }
    times.flush();
    workers.flush();
    if (times.fail() || workers.fail()) {
        throw std::runtime_error("cannot write benchmark results");
    }
}

void run_experiment(
    const routes::Timetable& timetable,
    const Query& query,
    const Experiment& experiment,
    const Settings& settings,
    std::ostream& times,
    std::ostream& workers
) {
    for (int i = 0; i < settings.warmup; ++i) {
        measure(timetable, query, experiment);
    }
    for (int repeat = 1; repeat <= settings.repeats; ++repeat) {
        auto measurement = measure(timetable, query, experiment);
        write_measurement(
            times,
            workers,
            query,
            experiment,
            measurement,
            repeat
        );
    }
    std::cout << experiment.kind << " Q" << query.number << ' '
              << experiment.implementation << " threads=" << experiment.threads
              << " grain=" << experiment.grain << std::endl;
}

std::vector<int> thread_counts(int cpus) {
    std::vector<int> counts;
    for (int count = 1; count < cpus; count *= 2) {
        counts.push_back(count);
    }
    counts.push_back(cpus);
    counts.push_back(2 * cpus);
    return counts;
}

void run_benchmark(
    const routes::Timetable& timetable,
    const std::vector<Query>& queries,
    const Settings& settings,
    const std::filesystem::path& directory
) {
    std::filesystem::create_directories(directory);
    std::ofstream times(directory / "stage1-times.csv");
    std::ofstream workers(directory / "stage1-workers.csv");
    std::ofstream metadata(directory / "stage1-settings.txt");
    if (!times.is_open() || !workers.is_open() || !metadata.is_open()) {
        throw std::runtime_error("cannot open benchmark output files");
    }
    metadata << "cpus=" << settings.cpus << "\nwarmup=" << settings.warmup
             << "\nrepeats=" << settings.repeats << '\n';
    metadata.close();
    times << "experiment,query,implementation,threads,grain,repeat,ms,count\n";
    workers << "experiment,query,implementation,threads,grain,repeat,worker,first_flights,routes,ms\n";
    times << std::fixed << std::setprecision(6);
    workers << std::fixed << std::setprecision(6);

    for (const auto& query : queries) {
        run_experiment(
            timetable,
            query,
            {"scaling", "seq", 1, 1},
            settings,
            times,
            workers
        );
        for (int threads : thread_counts(settings.cpus)) {
            for (const std::string implementation : {"parallel-static", "parallel-dynamic"}) {
                run_experiment(
                    timetable,
                    query,
                    {"scaling", implementation, threads, 1},
                    settings,
                    times,
                    workers
                );
            }
        }
    }

    for (const auto& query : queries) {
        if (query.number != 6) {
            continue;
        }
        for (int grain : {1, 2, 4, 8, 16, 32, 64}) {
            run_experiment(
                timetable,
                query,
                {"grain", "parallel-dynamic", settings.cpus, grain},
                settings,
                times,
                workers
            );
        }
    }
}

int main(int argc, char* argv[]) {
    if (argc != 7) {
        std::cerr << "Usage: routes_benchmark <schedule.bin> <queries.txt> <output-dir> <cpus> <warmup> <repeats>\n";
        return 1;
    }
    try {
        Settings settings = {
            positive_number(argv[4]),
            positive_number(argv[5]),
            positive_number(argv[6])
        };
        if (settings.repeats < 5) {
            throw std::invalid_argument("at least five measured repeats are required");
        }
        routes::Timetable timetable(argv[1]);
        auto queries = read_queries(timetable, argv[2]);
        run_benchmark(timetable, queries, settings, argv[3]);
    } catch (const std::exception& error) {
        std::cerr << error.what() << '\n';
        return 1;
    }
}
