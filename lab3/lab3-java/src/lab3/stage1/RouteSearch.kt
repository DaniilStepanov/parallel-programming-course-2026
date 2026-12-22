package lab3.stage1

import lab3.Schedule
import java.util.*
import java.util.concurrent.*
import java.util.concurrent.atomic.AtomicInteger
import java.util.stream.IntStream

private const val MINUTES_PER_DAY: DurationMinutes = 1440
private const val TOP_SIZE = 10
private const val NO_FLIGHT: FlightId = -1

internal data class Query(val from: AirportId, val to: AirportId, val day: DayIndex)

internal data class Route(val price: PriceRubles, val durationMinutes: DurationMinutes, val flightIds: List<FlightId>)

/** count включает все подходящие маршруты, а topRoutes — до десяти лучших. */
internal data class SearchResult(val count: RouteCount, val topRoutes: List<Route>)

internal enum class SearchMode { SEQUENTIAL, STREAM, POOL, POOL_SPLIT }

internal class SearchExecution(val mode: SearchMode, val threads: Int, val chunkSize: Int, val connectionChunk: Int) :
    AutoCloseable {
    val executor: ExecutorService? = when (mode) {
        SearchMode.SEQUENTIAL -> null
        SearchMode.STREAM -> ForkJoinPool(threads)
        SearchMode.POOL, SearchMode.POOL_SPLIT -> Executors.newFixedThreadPool(threads)
    }

    override fun close() {
        executor?.close()
    }
}

// При равной цене и длительности сравниваем ID рейсов слева направо.
private val routeOrder = compareBy<Route> { it.price }
    .thenBy { it.durationMinutes }
    .thenComparator { first, second ->
        for (index in 0..<minOf(first.flightIds.size, second.flightIds.size)) {
            val order = first.flightIds[index].compareTo(second.flightIds[index])
            if (order != 0) return@thenComparator order
        }
        first.flightIds.size.compareTo(second.flightIds.size)
    }

private class RouteAccumulator {
    private var count: RouteCount = 0L

    // Обратный порядок держит худший маршрут в голове очереди.
    private val top = PriorityQueue(TOP_SIZE, routeOrder.reversed())

    context(schedule: Schedule)
    fun add(
        price: PriceRubles,
        firstDeparture: ScheduleMinute,
        firstFlight: FlightId,
        secondFlight: FlightId = NO_FLIGHT,
        thirdFlight: FlightId = NO_FLIGHT,
    ) {
        count++
        val worst = if (top.size == TOP_SIZE) top.element() else null
        if (worst != null && price > worst.price) return

        val lastFlight = when {
            thirdFlight != NO_FLIGHT -> thirdFlight
            secondFlight != NO_FLIGHT -> secondFlight
            else -> firstFlight
        }
        val durationMinutes = schedule.arr(lastFlight) - firstDeparture
        if (worst != null && price == worst.price && durationMinutes > worst.durationMinutes) return

        val flightIds = when {
            secondFlight == NO_FLIGHT -> listOf(firstFlight)
            thirdFlight == NO_FLIGHT -> listOf(firstFlight, secondFlight)
            else -> listOf(firstFlight, secondFlight, thirdFlight)
        }
        offer(Route(price, durationMinutes, flightIds))
    }

    private fun offer(route: Route) {
        if (top.size == TOP_SIZE) {
            if (routeOrder.compare(route, top.element()) >= 0) return
            top.remove()
        }
        top.add(route)
    }

    fun mergeFrom(other: RouteAccumulator) {
        count += other.count
        other.top.forEach(::offer)
    }

    fun toResult(): SearchResult = SearchResult(count, top.sortedWith(routeOrder))
}

context(schedule: Schedule, flightIndex: FlightIndex)
internal fun search(query: Query, execution: SearchExecution, work: WorkerTimings? = null): SearchResult {
    if (query.from == query.to) return SearchResult(0L, emptyList())

    val firstFlights = flightIndex.departingFrom(query.from).flightIds
    val dayStart: ScheduleMinute = query.day * MINUTES_PER_DAY
    val firstIndices = firstFlights.departingBetween(dayStart..<(dayStart + MINUTES_PER_DAY))
    if (firstIndices.isEmpty()) return SearchResult(0L, emptyList())

    fun collectRange(accumulator: RouteAccumulator, indices: FlightPositionRange) = work.measure {
        for (index in indices) {
            accumulator.collectRoutesFromFirstFlight(query, firstFlights[index])
        }
    }

    return when (execution.mode) {
        SearchMode.SEQUENTIAL -> RouteAccumulator().also { collectRange(it, firstIndices) }
        SearchMode.STREAM -> requireNotNull(execution.executor).submit(Callable {
            IntStream.rangeClosed(firstIndices.first, firstIndices.last).parallel().collect(
                ::RouteAccumulator,
                { accumulator, index ->
                    work.measure {
                        accumulator.collectRoutesFromFirstFlight(
                            query,
                            firstFlights[index]
                        )
                    }
                },
                RouteAccumulator::mergeFrom,
            )
        }).get()

        SearchMode.POOL -> {
            val flightCount = firstIndices.last - firstIndices.first + 1
            val chunkSize = minOf(execution.chunkSize, flightCount)
            val chunkCount = (flightCount - 1) / chunkSize + 1
            execution.collectTasks(chunkCount) { accumulator, chunk ->
                val start = firstIndices.first + chunk * chunkSize
                val size = minOf(chunkSize, firstIndices.last - start + 1)
                collectRange(accumulator, start..<(start + size))
            }
        }

        SearchMode.POOL_SPLIT -> {
            val tasks = splitConnectionTasks(query, firstFlights, firstIndices, execution.connectionChunk)
            execution.collectTasks(tasks.size) { accumulator, taskIndex ->
                (val firstFlight, val positions) = tasks[taskIndex]
                work.measure { accumulator.collectRoutesFromFirstFlight(query, firstFlight, positions) }
            }
        }
    }.toResult()
}

private fun SearchExecution.collectTasks(count: Int, collect: (RouteAccumulator, Int) -> Unit): RouteAccumulator {
    val nextTask = AtomicInteger()
    val workers = List(minOf(threads, count)) {
        Callable {
            val accumulator = RouteAccumulator()
            while (true) {
                val task = nextTask.getAndIncrement()
                if (task >= count) break
                collect(accumulator, task)
            }
            accumulator
        }
    }
    val partials = requireNotNull(executor).invokeAll(workers)
    return RouteAccumulator().also { result -> partials.forEach { result.mergeFrom(it.get()) } }
}

private data class ConnectionTask(val firstFlight: FlightId, val positions: FlightPositionRange?) {
    val sizeEstimate: Int = positions?.let { it.last - it.first + 1 } ?: 0
}

context(schedule: Schedule, flightIndex: FlightIndex)
private fun splitConnectionTasks(
    query: Query,
    firstFlights: FlightIdArray,
    firstIndices: FlightPositionRange,
    chunkSize: Int,
): List<ConnectionTask> {
    val tasks = mutableListOf<ConnectionTask>()
    for (index in firstIndices) {
        val firstFlight = firstFlights[index]
        val stop = schedule.to(firstFlight)
        if (stop == query.from) continue
        if (stop == query.to) {
            tasks.add(ConnectionTask(firstFlight, null))
            continue
        }

        val positions = flightIndex.departingFrom(stop).flightIds.connectingPositionsAfter(schedule.arr(firstFlight))
        var start = positions.first
        while (start <= positions.last) {
            val size = minOf(chunkSize, positions.last - start + 1)
            tasks.add(ConnectionTask(firstFlight, start..<(start + size)))
            start += size
        }
    }
    tasks.sortByDescending(ConnectionTask::sizeEstimate)
    return tasks
}

internal class WorkerTimings {
    private class WorkerTime(val name: String, var nanos: Long = 0)

    // Поток один раз регистрирует свой счётчик, а затем пишет только в него.
    private val workers = ConcurrentLinkedQueue<WorkerTime>()
    private val currentWorker = ThreadLocal.withInitial {
        WorkerTime(Thread.currentThread().name).also { workers.add(it) }
    }

    fun record(nanos: Long) {
        currentWorker.get().nanos += nanos
    }

    /** Вызывается после завершения всех задач поиска. */
    fun elapsedByWorker(): Map<String, Long> =
        workers.associate { it.name to it.nanos }.toSortedMap()
}

private inline fun WorkerTimings?.measure(action: () -> Unit) {
    if (this == null) {
        action()
    } else {
        val start = System.nanoTime()
        action()
        record(System.nanoTime() - start)
    }
}

context(schedule: Schedule, flightIndex: FlightIndex)
private fun RouteAccumulator.collectRoutesFromFirstFlight(
    query: Query,
    firstFlight: FlightId,
    secondPositions: FlightPositionRange? = null,
) {
    val firstStop: AirportId = schedule.to(firstFlight)
    if (firstStop == query.from) return

    val firstDeparture: ScheduleMinute = schedule.dep(firstFlight)
    val firstPrice: PriceRubles = schedule.price(firstFlight)

    // Без пересадок. После прибытия в пункт назначения маршрут завершён.
    if (firstStop == query.to) {
        add(
            price = firstPrice,
            firstDeparture = firstDeparture,
            firstFlight = firstFlight,
        )
        return
    }

    val departures = flightIndex.departingFrom(firstStop).flightIds
    val secondFlights = if (secondPositions == null) {
        departures connectingFlightsAfter schedule.arr(firstFlight)
    } else {
        departures.flightsAt(secondPositions)
    }
    for (secondFlight in secondFlights) {
        val secondStop = schedule.to(secondFlight)
        if (secondStop == query.from || secondStop == firstStop) continue

        val prefixPrice = firstPrice + schedule.price(secondFlight)
        // Рейс в пункт назначения завершает маршрут после второго перелёта.
        if (secondStop == query.to) {
            add(
                price = prefixPrice,
                firstDeparture = firstDeparture,
                firstFlight = firstFlight,
                secondFlight = secondFlight,
            )
            continue
        }

        flightIndex.departingFrom(secondStop).forEachConnectingFlightTo(
            destination = query.to,
            arrival = schedule.arr(secondFlight)
        ) { thirdFlight ->
            add(
                price = prefixPrice + schedule.price(thirdFlight),
                firstDeparture = firstDeparture,
                firstFlight = firstFlight,
                secondFlight = secondFlight,
                thirdFlight = thirdFlight,
            )
        }
    }
}
