import com.github.ajalt.clikt.core.CliktCommand
import com.github.ajalt.clikt.parameters.arguments.argument
import com.github.ajalt.clikt.parameters.options.*
import com.github.ajalt.clikt.parameters.types.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import serializable.ConsistencyTestResults
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText

@Serializable
data class ConsistencyExperiment(
    val collectorType: CollectorType,
    val threads: Int,
    val iterations: Int,
    val seed: Long,
    val results: List<ConsistencyTestResults>,
    val environment: Map<String, String>
)

class ConsistencyCommand : CliktCommand(name = "consistency") {
    private val collectorType by argument("collector-type").enum<CollectorType> { it.name.lowercase() }
    private val threads by option("--threads").int().default(4)
        .check("Must be a positive number within the CPU count") { it in 1..Runtime.getRuntime().availableProcessors() }
    private val iterations by option("--iterations").int().default(10000).check("Must be positive") { it > 0 }
    private val runs by option("--runs").int().default(5).check("Must be positive") { it > 0 }
    private val seed by option("--seed").long().default(42)
    private val outputDir by option("--output-dir").path(canBeFile = false).default(Path.of("results"))

    override fun run() {
        require(collectorType != CollectorType.NOT_CONCURRENT) { "Use benchmark not_concurrent for the single-threaded baseline" }
        val results = List(runs) { run ->
            echo("Consistency run ${run + 1}/$runs: $collectorType")
            measureConsistency(collectorType.createMetricsCollector(), iterations, threads, seed + run) { _, _ -> }
                .also { echo(it.toPrettyString()) }
        }
        outputDir.createDirectories()
        outputDir.resolve("consistency_${collectorType.name.lowercase()}.json").writeText(
            Json.encodeToString(ConsistencyExperiment(collectorType, threads, iterations, seed, results, benchmarkEnvironment()))
        )
        if (collectorType != CollectorType.DOUBLE_BUFFER_NO_RECHECK && collectorType != CollectorType.NAIVELY_SYNCHRONIZED_EMPTY_BODY) {
            check(results.all { it.finalActualCount == it.finalExpectedCount }) { "Lost or duplicated records" }
        }
        if (collectorType == CollectorType.DOUBLE_BUFFER || collectorType == CollectorType.NAIVELY_SYNCHRONIZED) {
            check(results.all { result -> result.counts.filterKeys { it != ConsistencyType.CONSISTENT }.values.sum() == 0 })
        }
    }
}
