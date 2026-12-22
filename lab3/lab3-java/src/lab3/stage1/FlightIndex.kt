package lab3.stage1

import lab3.Schedule

private const val MIN_LAYOVER: DurationMinutes = 60
private const val MAX_LAYOVER: DurationMinutes = 360

/** Для каждого аэропорта хранит ID рейсов в порядке вылета. */
internal class FlightIndex(private val byOrigin: FlightsByAirport) {
    fun departingFrom(airport: AirportId): AirportDepartures = byOrigin[airport]
}

internal class AirportDepartures(size: Int) {
    val flightIds: FlightIdArray = IntArray(size)

    // Schedule хранит ID аэропорта в 16 битах. Позиции совпадают с flightIds.
    private val destinations = ShortArray(size)

    fun set(position: FlightPosition, flight: FlightId, destination: AirportId) {
        flightIds[position] = flight
        destinations[position] = destination.toShort()
    }

    context(schedule: Schedule)
    inline fun forEachConnectingFlightTo(destination: AirportId, arrival: ScheduleMinute, action: (FlightId) -> Unit) {
        for (position in flightIds.connectingPositionsAfter(arrival)) {
            if (destinations[position] == destination.toShort()) {
                action(flightIds[position])
            }
        }
    }
}

private class DepartureBucket {
    var size = 0
    var nextIndex: FlightPosition = 0
}

context(schedule: Schedule)
internal fun buildFlightIndex(): FlightIndex {
    val originSizes: FlightCounts = IntArray(schedule.nAirports)
    val departureBuckets: MutableMap<ScheduleMinute, DepartureBucket> = hashMapOf()
    // Сначала считаем размеры групп, чтобы выделить каждому массиву ровно нужное место.
    for (flight in 0..<schedule.nFlights) {
        originSizes[schedule.from(flight)]++
        departureBuckets.getOrPut(schedule.dep(flight), ::DepartureBucket).size++
    }

    val byDeparture = sortFlightIdsByDeparture(departureBuckets)
    val byOrigin: FlightsByAirport = Array(originSizes.size) { AirportDepartures(originSizes[it]) }
    val originOffsets: FlightOffsets = IntArray(schedule.nAirports)
    for (flight in byDeparture) {
        val from = schedule.from(flight)
        byOrigin[from].set(originOffsets[from]++, flight, schedule.to(flight))
    }

    return FlightIndex(byOrigin)
}

context(schedule: Schedule)
private fun sortFlightIdsByDeparture(departureBuckets: Map<ScheduleMinute, DepartureBucket>): FlightIdArray {
    // Каждой минуте отводим свой диапазон в общем массиве, в порядке вылета.
    var offset: FlightPosition = 0
    for (minute in departureBuckets.keys.sorted()) {
        val bucket = departureBuckets.getValue(minute)
        bucket.nextIndex = offset
        offset += bucket.size
    }

    val byDeparture = IntArray(schedule.nFlights)
    // Обход по возрастанию ID задаёт порядок рейсов внутри одной минуты.
    for (flight: FlightId in 0..<schedule.nFlights) {
        val bucket = departureBuckets.getValue(schedule.dep(flight))
        byDeparture[bucket.nextIndex++] = flight
    }
    return byDeparture
}

/** Перебирает рейсы в окне пересадки прямо по исходному массиву. */
context(schedule: Schedule)
internal infix fun FlightIdArray.connectingFlightsAfter(arrival: ScheduleMinute): Iterable<FlightId> {
    return flightsAt(connectingPositionsAfter(arrival))
}

internal fun FlightIdArray.flightsAt(positions: FlightPositionRange): Iterable<FlightId> {
    if (positions.isEmpty()) return emptyList()

    return Iterable {
        object : IntIterator() {
            private var position: FlightPosition = positions.first

            override fun hasNext(): Boolean = position <= positions.last

            override fun nextInt(): FlightId {
                if (!hasNext()) throw NoSuchElementException()
                return this@flightsAt[position++]
            }
        }
    }
}

context(schedule: Schedule)
internal fun FlightIdArray.connectingPositionsAfter(arrival: ScheduleMinute): FlightPositionRange =
    departingBetween((arrival + MIN_LAYOVER)..(arrival + MAX_LAYOVER))

context(schedule: Schedule)
internal fun FlightIdArray.departingBetween(minutes: DepartureWindow): FlightPositionRange {
    if (minutes.isEmpty()) return IntRange.EMPTY

    val firstIndex = departureLowerBound(minutes.first)
    val endIndex = if (minutes.last == Int.MAX_VALUE) {
        size
    } else {
        departureLowerBound(minutes.last + 1)
    }
    return firstIndex..<endIndex
}

context(schedule: Schedule)
private fun FlightIdArray.departureLowerBound(minute: ScheduleMinute): FlightPosition {
    // Граница расположена перед всеми рейсами этой минуты, поэтому ищем позицию вставки.
    val result = asList().binarySearch { flight ->
        if (schedule.dep(flight) < minute) -1 else 1
    }
    return -result - 1
}
