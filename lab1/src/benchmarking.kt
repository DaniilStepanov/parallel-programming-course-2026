import arrow.fx.coroutines.CountDownLatch
import collectors.MetricsCollector
import kotlinx.coroutines.*
import org.apache.commons.math3.distribution.ZipfDistribution
import org.apache.commons.math3.random.RandomGeneratorFactory
import serializable.BenchmarkPoint
import serializable.ConsistencyTestResults
import java.util.*
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.random.Random
import kotlin.random.asJavaRandom
import kotlin.time.Duration
import kotlin.time.DurationUnit
import kotlin.time.measureTime
import kotlin.time.measureTimedValue

private const val MAX_METRIC = 1023
private const val ZIPF_EXPONENT = 1.15

fun Random.metricsDistribution(): ZipfDistribution {
    val randomGenerator = RandomGeneratorFactory.createRandomGenerator(asJavaRandom())!!
    return ZipfDistribution(randomGenerator, MAX_METRIC, ZIPF_EXPONENT)
}

fun Random.generateMetrics(size: Int): IntArray = metricsDistribution().sample(size)!!

@OptIn(ExperimentalAtomicApi::class)
data class ParallelRun<T>(
    private val beActive: AtomicBoolean,
    private val runs: List<Deferred<T>>,
    private val dispatchers: List<ExecutorCoroutineDispatcher>
) {
    fun stop() = beActive.store(false)
    suspend fun awaitAll(): List<T> {
        stop()
        return try {
            runs.awaitAll()
        } finally {
            withContext(NonCancellable) {
                runs.joinAll()
                dispatchers.forEach { it.close() }
            }
        }
    }
}

@OptIn(DelicateCoroutinesApi::class, ExperimentalCoroutinesApi::class, ExperimentalAtomicApi::class)
private fun <T> CoroutineScope.runParallel(
    threads: Int,
    action: suspend CoroutineScope.(threadId: Int, beActive: AtomicBoolean) -> T
): ParallelRun<T> {
    val beActive = AtomicBoolean(true)
    val dispatchers = List(threads) { newSingleThreadContext("worker$it") }
    return ParallelRun(
        beActive = beActive,
        runs = (0..<threads).map {
            async(dispatchers[it]) {
                try {
                    action(it, beActive)
                } catch (failure: Throwable) {
                    beActive.store(false)
                    throw failure
                }
            }
        },
        dispatchers = dispatchers
    )
}

private data class BenchmarkRun(val operations: Long, val operationsPerMillisecond: Double)

@OptIn(ExperimentalAtomicApi::class)
private fun singleBenchmarkRun(
    collector: MetricsCollector,
    values: IntArray,
    threads: Int,
    time: Duration
): BenchmarkRun = runBlocking {
    require(values.isNotEmpty())
    require(time.isPositive() && time.isFinite())
    val ready = CountDownLatch(threads.toLong())
    val latch = CountDownLatch(1)
    val run = runParallel(threads) { thread, beActive ->
        var localCount = 0L
        var i = (thread * 1000L % values.size).toInt()
        ready.countDown()
        latch.await()
        while (beActive.load()) {
            collector.record(values[i])
            localCount++
            i++
            if (i == values.size) i = 0
        }
        localCount
    }
    ready.await()
    val timeMilliseconds = try {
        measureTime {
            latch.countDown()
            delay(time)
            run.stop()
        }.toDouble(DurationUnit.MILLISECONDS)
    } finally {
        run.stop()
    }
    val operations = run.awaitAll().sum()
    BenchmarkRun(operations, operations / timeMilliseconds)
}

fun MetricsCollector.benchmark(
    values: IntArray,
    threads: Int,
    time: Duration,
    repeats: Int,
    onWarmupStart: () -> Unit,
    onWarmupEnd: (Duration) -> Unit,
    onIterationStart: (Int) -> Unit,
    onIterationEnd: (Int, Duration) -> Unit
): BenchmarkPoint {
    require(repeats > 0)
    onWarmupStart()

    val (warmupOps, duration) = measureTimedValue { singleBenchmarkRun(this, values, threads, time) }
    var expectedCount = warmupOps.operations
    onWarmupEnd(duration)
    val ops = DoubleArray(repeats) {
        onIterationStart(it)
        val (res, iterDuration) = measureTimedValue { singleBenchmarkRun(this, values, threads, time) }
        onIterationEnd(it, iterDuration)
        expectedCount += res.operations
        res.operationsPerMillisecond
    }
    val finalSnapshot = snapshot()
    println("${INDENT}After join: snapshot.count=${finalSnapshot.count}, record calls=$expectedCount")
    return BenchmarkPoint(
        warmupOps = warmupOps.operationsPerMillisecond,
        ops = ops,
        finalExpectedCount = expectedCount,
        finalActualCount = finalSnapshot.count
    )
}

@OptIn(ExperimentalAtomicApi::class)
fun measureConsistency(
    collector: MetricsCollector,
    iterations: Int,
    threads: Int,
    seed: Long,
    onNewMeasurement: (Int, ConsistencyType) -> Unit
): ConsistencyTestResults {
    require(iterations > 0)
    require(threads > 0)
    return runBlocking {
        val values = Random(seed).generateMetrics(1 shl 20)
        val ready = CountDownLatch(threads.toLong())
        val start = CountDownLatch(1)
        val started = CountDownLatch(threads.toLong())
        val runs = runParallel(threads) { thread, beActive ->
            var ops = 0L
            var i = (thread * 1000L % values.size).toInt()
            ready.countDown()
            start.await()
            while (beActive.load()) {
                collector.record(values[i])
                ops++
                if (ops == 1L) started.countDown()
                i++
                if (i == values.size) i = 0
            }
            ops
        }
        val counts = try {
            ready.await()
            start.countDown()
            started.await()
            (0..<iterations).countsMap {
                val res = collector.snapshot().measureConsistency()
                onNewMeasurement(it, res)
                res
            }
        } finally {
            runs.stop()
        }
        val finalCount = runs.awaitAll().sum()

        ConsistencyTestResults(counts, finalCount, collector.snapshot().count)
    }
}

// A baseline is single-threaded; reading it concurrently would introduce a
// data race that is outside Stage 0. Check it on the calling thread instead.
fun measureSequentialConsistency(
    collector: MetricsCollector,
    iterations: Int,
    seed: Long
): ConsistencyTestResults {
    val values = Random(seed).generateMetrics(iterations)
    val counts = values.asIterable().countsMap { value ->
        collector.record(value)
        collector.snapshot().measureConsistency()
    }
    return ConsistencyTestResults(counts, iterations.toLong(), collector.snapshot().count)
}

private inline fun <T, reified R : Enum<R>> Iterable<T>.countsMap(transform: (T) -> R): Map<R, Int> {
    val enumMap: MutableMap<R, Int> = EnumMap(R::class.java)
    forEach {
        enumMap.merge(transform(it), 1, Int::plus)
    }
    return enumMap
}
