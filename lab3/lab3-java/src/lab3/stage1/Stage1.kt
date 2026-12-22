package lab3.stage1

import lab3.Schedule
import java.nio.file.Path
import kotlin.io.path.bufferedWriter
import kotlin.io.path.readLines
import kotlin.io.path.writeLines
import kotlin.time.measureTimedValue

private val WHITESPACE = Regex("\\s+")

fun main(args: Array<String>) {
    val options = SearchOptions.parse(args)
    context(Schedule.open(options.dataDirectory.resolve("schedule.bin"))) {
        val queries = readQueries(options.dataDirectory.resolve("queries.txt"))
        val selected = if (options.queryNumbers.isEmpty()) queries.withIndex().toList() else {
            options.queryNumbers.map { number ->
                require(number in 1..queries.size) { "Unknown query Q$number" }
                IndexedValue(number - 1, queries[number - 1])
            }
        }

        SearchExecution(options.mode, options.threads, options.chunkSize, options.connectionChunk).use { execution ->
            val outputFile = options.outputFile
            if (outputFile == null) {
                runQueries(selected, System.out, execution, options)
            } else {
                outputFile.bufferedWriter().use { runQueries(selected, it, execution, options) }
            }
        }
    }
}

context(schedule: Schedule)
private fun readQueries(file: Path): List<Query> = file.readLines().mapIndexedNotNull { index, line ->
    if (line.isBlank()) return@mapIndexedNotNull null

    val location = "$file:${index + 1}"
    val fields = line.trim().split(WHITESPACE)
    require(fields.size == 3) { "$location: expected FROM TO D" }

    val [fromCode, toCode, dayText] = fields
    val from: AirportId = schedule.airportId(fromCode)
    require(from >= 0) { "$location: unknown airport $fromCode" }
    val to: AirportId = schedule.airportId(toCode)
    require(to >= 0) { "$location: unknown airport $toCode" }
    val day: DayIndex? = dayText.toIntOrNull()
    require(day != null && day in 0..6) { "$location: expected a departure day from 0 to 6" }

    Query(from, to, day)
}

context(schedule: Schedule)
private fun runQueries(
    queries: List<IndexedValue<Query>>,
    output: Appendable,
    execution: SearchExecution,
    options: SearchOptions,
) = context(buildFlightIndex()) {
    repeat(options.warmup) {
        queries.forEach { (val query = value) ->
            search(query, execution)
        }
    }
    repeat(options.repeats) {
        queries.forEach { (val index, val query = value) ->
            (val value, val duration) = measureTimedValue { search(query, execution) }
            val from = schedule.airportCode(query.from)
            val to = schedule.airportCode(query.to)
            output.appendLine(
                "Q${index + 1} $from $to ${query.day} count=${value.count} ms=${duration.inWholeMilliseconds}"
            )

            value.topRoutes.forEach { (val price, val durationMinutes, val flightIds) ->
                output.appendLine("  $price $durationMinutes ${flightIds.joinToString("-")}")
            }
        }
    }

    options.workFile?.writeLines(
        lines = buildList {
            add("query,worker,busy_ms")
            for ([index, query] in queries) {
                val timings = WorkerTimings()
                search(query, execution, timings)
                for ((worker, nanos) in timings.elapsedByWorker()) {
                    add("Q${index + 1},$worker,${nanos / 1e6}")
                }
            }
        },
    )
}
