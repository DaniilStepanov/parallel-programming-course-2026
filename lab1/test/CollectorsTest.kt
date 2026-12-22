import collectors.*
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import kotlin.random.Random
import kotlin.test.*
import kotlin.time.Duration.Companion.milliseconds

class CollectorsTest {
    private val recordingTypes = CollectorType.entries.filter {
        it != CollectorType.NAIVELY_SYNCHRONIZED_EMPTY_BODY && it != CollectorType.DOUBLE_BUFFER_NO_RECHECK
    }

    @Test
    fun summaryBucketsPercentilesAndIndependentCopies() {
        val values = listOf(0, 3, 4, 8, 1023, 1024, 4096)
        for (type in recordingTypes) {
            val collector = type.createMetricsCollector()
            values.forEach(collector::record)
            val snapshot = collector.snapshot()
            assertEquals(7, snapshot.count, "$type count")
            assertEquals(values.sum().toLong(), snapshot.sum, "$type sum")
            assertEquals(0, snapshot.min, "$type min")
            assertEquals(4096, snapshot.max, "$type max")
            assertEquals(2, snapshot.buckets[0], "$type first bucket")
            assertEquals(3, snapshot.buckets[255], "$type last bucket")
            assertEquals(8, snapshot.p50, "$type p50")
            assertEquals(1020, snapshot.p99, "$type p99")
            collector.record(0)
            assertEquals(7, snapshot.buckets.sum(), "$type previous snapshot changed")
            snapshot.buckets[0] = 999
            assertEquals(8, collector.snapshot().count, "$type count after another record")
            assertEquals(8, collector.snapshot().buckets.sum(), "$type exposed internal buckets")
        }
    }

    @Test
    fun emptyLockIntentionallyDoesNotRecord() {
        val collector = CollectorType.NAIVELY_SYNCHRONIZED_EMPTY_BODY.createMetricsCollector()
        repeat(100) { collector.record(it) }
        assertEquals(0, collector.snapshot().count)
        assertEquals(0, collector.snapshot().buckets.sum())
    }

    @Test
    fun percentilesUseSummaryCountAndTolerateIntentionallyTornSnapshots() {
        val buckets = LongArray(256).apply { this[0] = 30; this[1] = 70 }
        assertEquals(0, Snapshot(buckets, 50, 0, 0, 7).p50)
        assertEquals(1020, Snapshot(buckets, 200, 0, 0, 7).p99)
    }

    @Test
    fun parallelWritersRetainEveryBucketAndSummaryAfterJoin() {
        for (type in recordingTypes.filter { it != CollectorType.NOT_CONCURRENT }) {
            val collector = type.createMetricsCollector()
            val expected = BaseMetricsCollector()
            for (thread in 0..<4) repeat(20000) { expected.record((it + thread * 17) % 1024) }
            val pool = Executors.newFixedThreadPool(4)
            try {
                val start = CountDownLatch(1)
                val writers = (0..<4).map { thread ->
                    pool.submit { start.await(); repeat(20000) { collector.record((it + thread * 17) % 1024) } }
                }
                start.countDown()
                writers.forEach { it.get() }
                assertEquals(expected.snapshot(), collector.snapshot(), type.name)
                assertEquals(expected.snapshot(), collector.snapshot(), "$type repeated snapshot")
            } finally {
                pool.shutdownNow()
            }
        }
    }

    @Test
    fun doubleBufferSupportsConcurrentReadersAndPreservesMinAcrossClears() {
        val collector = DoubleBufferMetricsCollector()
        val pool = Executors.newFixedThreadPool(6)
        try {
            val start = CountDownLatch(1)
            val writers = (0..<4).map {
                pool.submit { start.await(); repeat(50000) { collector.record(7) } }
            }
            val readers = (0..<2).map {
                pool.submit {
                    start.await()
                    var previous = 0L
                    repeat(2000) {
                        val snapshot = collector.snapshot()
                        assertEquals(snapshot.count, snapshot.buckets.sum())
                        assertEquals(snapshot.count * 7, snapshot.sum)
                        assertTrue(snapshot.count >= previous)
                        previous = snapshot.count
                    }
                }
            }
            start.countDown()
            (writers + readers).forEach { it.get() }
            val final = collector.snapshot()
            assertEquals(200000, final.count)
            assertEquals(7, final.min)
            assertEquals(7, final.max)
            assertEquals(final, collector.snapshot())
            collector.record(9)
            assertEquals(7, collector.snapshot().min)
            assertEquals(200001, collector.snapshot().count)
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun stressHarnessRequiresActualWritesAndChecksFinalCount() {
        val result = measureConsistency(DoubleBufferMetricsCollector(), 1000, 4, 42) { _, _ -> }
        assertEquals(mapOf(ConsistencyType.CONSISTENT to 1000), result.counts)
        assertTrue(result.finalExpectedCount >= 4)
        assertEquals(result.finalExpectedCount, result.finalActualCount)
    }

    @Test
    fun benchmarkWrapsSmallInputAndConsumesItsResult() {
        val point = DoubleBufferMetricsCollector().benchmark(
            intArrayOf(1, 2, 3), 4, 10.milliseconds, 1, {}, {}, {}, { _, _ -> }
        )
        assertTrue(point.ops.single() > 0)
        assertEquals(point.finalExpectedCount, point.finalActualCount)
    }

    @Test
    fun zipfInputHasFixedSeedAndHotBucketAndShard() {
        val values = Random(42).generateMetrics(1 shl 20)
        assertContentEquals(values, Random(42).generateMetrics(1 shl 20))
        assertTrue(values.all { it in 1..1023 })
        assertTrue(values.count { it < 4 }.toDouble() / values.size in 0.25..0.40)
        assertTrue(values.count { (it / 4) % 16 == 0 }.toDouble() / values.size in 0.30..0.45)
    }
}
