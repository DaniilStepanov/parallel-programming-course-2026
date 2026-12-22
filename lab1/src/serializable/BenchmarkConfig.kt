package serializable

import CollectorType
import kotlinx.serialization.Serializable
import kotlin.time.Duration

@Serializable
data class BenchmarkConfig(
    val collectorType: CollectorType,
    val inputSize: Int,
    val singleRunTime: Duration,
    val maxThreads: Int,
    val consistencyTestThreads: Int,
    val consistencyIterations: Int,
    val repeats: Int,
    val seed: Long,
    val threadCounts: List<Int> = (1..maxThreads).toList(),
) {
    init {
        val availableProcessors = Runtime.getRuntime().availableProcessors()
        require(inputSize > 0)
        require(maxThreads in 1..availableProcessors)
        require(repeats > 0)
        require(singleRunTime.isPositive() && singleRunTime.isFinite())
        require(consistencyIterations > 0)
        require(consistencyTestThreads in 1..maxThreads)
        require(threadCounts.isNotEmpty() && threadCounts.all { it in 1..maxThreads })
        require(threadCounts.distinct().size == threadCounts.size)
        require(collectorType != CollectorType.NOT_CONCURRENT || (threadCounts == listOf(1) && consistencyTestThreads == 1)) {
            "The unsynchronized baseline only supports one thread"
        }
    }
}
