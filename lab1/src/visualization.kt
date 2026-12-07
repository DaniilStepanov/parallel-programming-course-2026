import org.jetbrains.kotlinx.kandy.dsl.plot
import org.jetbrains.kotlinx.kandy.ir.Plot
import org.jetbrains.kotlinx.kandy.letsplot.feature.layout
import org.jetbrains.kotlinx.kandy.letsplot.layers.points
import serializable.BenchmarkFile


fun BenchmarkFile.visualize(): Plot {
    require(results.isNotEmpty()) { "Benchmark results must not be empty" }

    val measurements = results.entries
        .sortedBy { it.key }
        .flatMap { (threads, point) ->
            point.ops.map { ops -> threads to ops }
        }
    val threads = measurements.map { it.first }
    val millionOperationsPerSecond = measurements.map { it.second / 1000 }

    return plot(mapOf("Threads" to threads, "Million ops/s" to millionOperationsPerSecond)) {
        points {
            x("Threads") {
                axis.name = "Threads"
                axis.breaks(results.keys.sorted())
            }
            y("Million ops/s") { axis.name = "Million operations per second" }
            size = 4.0
        }
        layout.title = config.collectorType.name
    }
}
