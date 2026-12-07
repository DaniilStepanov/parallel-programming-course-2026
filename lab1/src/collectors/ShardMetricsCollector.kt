package collectors

import Snapshot
import kotlin.concurrent.atomics.AtomicLong
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.concurrent.atomics.incrementAndFetch
import kotlin.math.min

private const val LOCKS_COUNT = 16

@OptIn(ExperimentalAtomicApi::class)
class ShardMetricsCollector : MetricsCollector {
    private val bucketsLocks = List(LOCKS_COUNT) {
        Any()
    }
    private val buckets = LongArray(BUCKETS_COUNT)
    private val count = AtomicLong(0)
    private val sum = AtomicLong(0)
    private val min = AtomicLong(Long.MAX_VALUE)
    private val max = AtomicLong(0)
    override fun record(value: Int) {
        val bucketIndex = min(value / 4, buckets.lastIndex)
        synchronized(bucketsLocks[bucketIndex % LOCKS_COUNT]) {
            buckets[bucketIndex]++
        }
        count.incrementAndFetch()
        sum.addAndFetch(value.toLong())
        var currentMin = min.load()
        while (value < currentMin && !min.compareAndSet(currentMin, value.toLong())) {
            currentMin = min.load()
        }
        var currentMax = max.load()
        while (value > currentMax && !max.compareAndSet(currentMax, value.toLong())) {
            currentMax = max.load()
        }
    }

    private fun copyBuckets(): LongArray {
        val result = LongArray(buckets.size)
        bucketsLocks.forEachIndexed { lockIndex, lock ->
            synchronized(lock) {
                for (i in lockIndex..<BUCKETS_COUNT step LOCKS_COUNT) {
                    result[i] = buckets[i]
                }
            }
        }
        return result
    }

    override fun snapshot(): Snapshot {
        val copiedBuckets = copyBuckets()
        return Snapshot(copiedBuckets, count.load(), sum.load(), min.load(), max.load())
    }
}
