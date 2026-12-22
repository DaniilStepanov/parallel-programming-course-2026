package lab3

import java.time.Duration
import java.util.concurrent.*
import java.util.concurrent.atomic.AtomicBoolean

class StudentAggregator private constructor(private val implementation: Aggregator) : Aggregator by implementation {
    constructor(kit: Kit) : this(PriceSearches(kit, Executors.newFixedThreadPool(kit.intOption("pool", 128))))

    override fun close() = implementation.close()
}

private class PriceSearches(
    kit: Kit,
    private val workers: ExecutorService,
) : Aggregator {
    private val prices = AirlinePrices(kit)
    private val deadlines = ScheduledThreadPoolExecutor(1).apply { removeOnCancelPolicy = true }

    override fun search(search: Search): CompletableFuture<Answer> {
        val cutoff = prices.cutoff(search)
        val requests = search.priceKeys()
            .associateWith { PriceRequest(it, search.id(), cutoff) }
        val pending = requests.values
        val ready = CompletableFuture.allOf(
            *pending.map { it.result }.toTypedArray()
        )
        val expiry = deadlines.schedule(
            { pending.forEach { it.expireIfQueued() } },
            (cutoff - System.nanoTime()).coerceAtLeast(0),
            TimeUnit.NANOSECONDS,
        )
        pending.forEach(workers::execute)
        return ready.thenApply {
            search.answerFrom { key -> requests.getValue(key).result.join() }
        }.whenComplete { _, _ -> expiry.cancel(false) }
    }

    private inner class PriceRequest(
        private val key: PriceKey,
        private val searchId: Long,
        private val cutoff: Long,
    ) : Runnable {
        private val claimed = AtomicBoolean()
        val result = CompletableFuture<PriceResult>()

        override fun run() {
            if (!claimed.compareAndSet(false, true)) return
            try {
                result.complete(prices.get(key, searchId, cutoff))
            } catch (_: InterruptedException) {
                // AirlineClient.get отправляет CANCEL перед выходом по прерыванию.
                Thread.currentThread().interrupt()
                result.complete(PriceResult.TIMEOUT)
            } catch (error: RuntimeException) {
                result.completeExceptionally(error)
            }
        }

        fun expireIfQueued() {
            if (!claimed.compareAndSet(false, true)) return
            (workers as? ThreadPoolExecutor)?.remove(this)
            result.complete(PriceResult.TIMEOUT)
        }
    }

    override fun close() {
        workers.close()
        deadlines.close()
    }
}

internal class AirlinePrices(private val kit: Kit) {
    private val permits = kit.limits().mapValues { [_, limit] -> Semaphore(limit, true) }
    private val reserve = Duration.ofMillis(kit.intOption("margin-ms", 12).toLong()).also {
        require(it > Duration.ZERO && it < Duration.ofMillis(300)) { "margin-ms must be between 1 and 299" }
    }
    private val retries = kit.intOption("retries", 2).also { require(it >= 0) { "retries must be non-negative" } }

    fun cutoff(search: Search): Long = search.deadlineNanos() - reserve.toNanos()

    fun get(key: PriceKey, searchId: Long, cutoff: Long): PriceResult {
        val permit = permits.getValue(key.airline())
        var retriesLeft = retries
        while (true) {
            val wait = cutoff - System.nanoTime()
            if (wait <= 0 || !permit.tryAcquire(wait, TimeUnit.NANOSECONDS)) return PriceResult.TIMEOUT
            val reply = try {
                val remaining = cutoff - System.nanoTime()
                if (remaining <= 0) return PriceResult.TIMEOUT
                kit.client().get(key, searchId, Duration.ofNanos(remaining))
            } finally {
                // При таймауте get отправляет CANCEL до освобождения места у авиакомпании.
                permit.release()
            }
            if (reply.kind() != PriceResult.Kind.ERR || retriesLeft == 0) return reply
            retriesLeft--
        }
    }
}

internal fun Search.priceKeys(): Set<PriceKey> = buildSet {
    for (route in routes()) {
        for (flight in route.flights())
            add(flight.priceKey())
    }
}

internal fun Search.answerFrom(price: (PriceKey) -> PriceResult): Answer =
    Answer.of(this, routes().map { route -> priceRoute(route, price) })

private fun priceRoute(route: Search.Route, price: (PriceKey) -> PriceResult): Answer.RouteResult {
    var complete = true
    var sum = 0
    for (flight in route.flights()) {
        val result = price(flight.priceKey())
        if (!result.ok()) {
            complete = false
            continue
        }
        val amount = result.priceOf(flight.id())
        if (amount < 0) return Answer.RouteResult.NO_SEATS
        sum += amount
    }
    return if (complete) {
        Answer.RouteResult.priced(sum)
    } else {
        Answer.RouteResult.UNPRICED
    }
}
