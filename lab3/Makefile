CXX = clang++
CXXFLAGS = -O2 -std=c++20 -Wall -Wextra -pthread
THREADS ?= 4
GRAIN ?= 1
CPUS ?= 12
WARMUP ?= 1
REPEATS ?= 5
PYTHON ?= venv/bin/python
STAGE2_CXX ?= $(CXX)
BOOST_FLAGS ?=
PORT ?= 7700
POOL ?= 128
RATE ?= 25
SECONDS ?= 20
STAGE2_WARMUP ?= 5
MOCK_THREADS ?= 6

STAGE2_SOURCES = student-cpp/src/harness.cpp \
                 student-cpp/src/kit.cpp \
                 student-cpp/src/schedule.cpp \
                 student-cpp/src/airline_client.cpp \
                 student-cpp/src/pricing_engine.cpp \
                 student-cpp/src/blocking_aggregator.cpp \
                 student-cpp/src/async_aggregator.cpp

STAGE2_HEADERS = student-cpp/src/aggregator.hpp \
                 student-cpp/src/airline_client.hpp \
                 student-cpp/src/schedule.hpp \
                 student-cpp/src/pricing.hpp \
                 student-cpp/src/pricing_engine.hpp

ROUTE_SOURCES = student-cpp/src/routes_main.cpp \
                student-cpp/src/route_search.cpp \
                student-cpp/src/parallel_static.cpp \
                student-cpp/src/parallel_dynamic.cpp \
                student-cpp/src/schedule.cpp

ROUTE_HEADERS = student-cpp/src/route_search.hpp student-cpp/src/schedule.hpp
BENCHMARK_SOURCES = student-cpp/src/routes_benchmark.cpp $(filter-out student-cpp/src/routes_main.cpp,$(ROUTE_SOURCES))

.PHONY: prepare
prepare: build/gen
	./build/gen --seed 2026 --out data
	shasum -a 256 data/schedule.bin

.PHONY: inspect
inspect: build/inspect
	./build/inspect data/schedule.bin

build/gen: student-cpp/tools/gen.cpp
	mkdir -p build
	$(CXX) $(CXXFLAGS) $< -o $@

build/inspect: student-cpp/src/inspect.cpp student-cpp/src/schedule.cpp student-cpp/src/schedule.hpp
	mkdir -p build
	$(CXX) $(CXXFLAGS) -Istudent-cpp/src student-cpp/src/inspect.cpp student-cpp/src/schedule.cpp -o $@

.PHONY: routes
routes: build/routes

build/routes: $(ROUTE_SOURCES) $(ROUTE_HEADERS)
	mkdir -p build
	$(CXX) $(CXXFLAGS) -Istudent-cpp/src $(ROUTE_SOURCES) -o $@

.PHONY: stage1-seq
stage1-seq: build/routes
	mkdir -p results
	./build/routes data/schedule.bin data/queries.txt > results/seq.txt
	CXX=$(CXX) bash student-cpp/check.sh results/seq.txt

.PHONY: stage1-parallel-static
stage1-parallel-static: build/routes
	mkdir -p results
	./build/routes data/schedule.bin data/queries.txt --impl parallel-static --threads $(THREADS) --stats results/parallel-static-$(THREADS)-workers.csv > results/parallel-static-$(THREADS).txt
	CXX=$(CXX) bash student-cpp/check.sh results/parallel-static-$(THREADS).txt

.PHONY: stage1-parallel-dynamic
stage1-parallel-dynamic: build/routes
	mkdir -p results
	./build/routes data/schedule.bin data/queries.txt \
		--impl parallel-dynamic --threads $(THREADS) --grain $(GRAIN) \
		--stats results/parallel-dynamic-$(THREADS)-grain-$(GRAIN)-workers.csv \
		> results/parallel-dynamic-$(THREADS)-grain-$(GRAIN).txt
	CXX=$(CXX) bash student-cpp/check.sh results/parallel-dynamic-$(THREADS)-grain-$(GRAIN).txt

build/routes_benchmark: $(BENCHMARK_SOURCES) $(ROUTE_HEADERS)
	mkdir -p build
	$(CXX) $(CXXFLAGS) -Istudent-cpp/src $(BENCHMARK_SOURCES) -o $@

.PHONY: stage1-benchmark
stage1-benchmark: build/routes_benchmark
	./build/routes_benchmark data/schedule.bin data/queries.txt results $(CPUS) $(WARMUP) $(REPEATS)

.PHONY: stage1-plots
stage1-plots:
	$(PYTHON) plot_stage1.py --results results

.PHONY: stage2
stage2: build/stage2 build/airlines_mock

build/stage2: $(STAGE2_SOURCES) $(STAGE2_HEADERS)
	mkdir -p build
	$(STAGE2_CXX) $(CXXFLAGS) $(BOOST_FLAGS) -Wno-unused-parameter $(STAGE2_SOURCES) -o $@

build/airlines_mock: student-cpp/tools/mock.cpp student-cpp/src/pricing.hpp
	mkdir -p build
	$(STAGE2_CXX) $(CXXFLAGS) $(BOOST_FLAGS) student-cpp/tools/mock.cpp -o $@

.PHONY: stage2-mock
stage2-mock: build/airlines_mock
	./build/airlines_mock --schedule data/schedule.bin --airlines data/airlines.conf --port $(PORT) --threads $(MOCK_THREADS)

.PHONY: stage2-blocking
stage2-blocking: build/stage2
	./build/stage2 --data data --impl blocking --port $(PORT) --rate $(RATE) \
		--seconds $(SECONDS) --warmup $(STAGE2_WARMUP) --opt pool=$(POOL)

.PHONY: stage2-async
stage2-async: build/stage2
	./build/stage2 --data data --impl async --port $(PORT) --rate $(RATE) \
		--seconds $(SECONDS) --warmup $(STAGE2_WARMUP)

.PHONY: stage2-benchmark
stage2-benchmark: build/stage2
	$(PYTHON) benchmark_stage2.py --port $(PORT) --seconds $(SECONDS) --warmup $(STAGE2_WARMUP)

.PHONY: stage2-plots
stage2-plots:
	$(PYTHON) plot_stage2.py --results results/stage2
