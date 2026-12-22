package lab3.stage1

internal typealias AirportId = Int
internal typealias FlightId = Int

// FlightId указывает запись в расписании, FlightPosition — позицию в массиве ID.
internal typealias FlightPosition = Int
internal typealias FlightPositionRange = IntRange

internal typealias DayIndex = Int
internal typealias ScheduleMinute = Int
internal typealias DurationMinutes = Int
internal typealias DepartureWindow = IntRange
internal typealias PriceRubles = Int
internal typealias RouteCount = Long

internal typealias FlightIdArray = IntArray
internal typealias FlightsByAirport = Array<AirportDepartures>
internal typealias FlightCounts = IntArray
internal typealias FlightOffsets = IntArray
