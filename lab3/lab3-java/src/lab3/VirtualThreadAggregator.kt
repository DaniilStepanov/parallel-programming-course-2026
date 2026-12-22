package lab3

import java.util.concurrent.Callable
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executors
import java.util.concurrent.Semaphore

/** Адаптер к обязательной для стенда сигнатуре Aggregator.search. */
class VirtualThreadAggregator(kit: Kit) : Aggregator {
    private val searches = VirtualPriceSearches(kit)

    override fun search(search: Search): CompletableFuture<Answer> {
        val answer = CompletableFuture<Answer>()
        searches.start(search) { result ->
            val failure = result.exceptionOrNull()
            if (failure == null) {
                answer.complete(result.getOrThrow())
            } else {
                answer.completeExceptionally(failure)
            }
        }
        return answer
    }

    override fun close() = searches.close()
}

private class VirtualPriceSearches(kit: Kit) : AutoCloseable {
    private val prices = AirlinePrices(kit)
    private val slots = Semaphore(
        kit.intOption(
            "max-searches",
            64
        ).also {
            require(it > 0) { "max-searches must be positive" }
        },
    )
    private val coordinators = Executors.newVirtualThreadPerTaskExecutor()
    private val requests = Executors.newVirtualThreadPerTaskExecutor()

    fun start(search: Search, finish: (Result<Answer>) -> Unit) {
        if (!slots.tryAcquire()) {
            finish(Result.success(search.answerFrom { PriceResult.TIMEOUT }))
            return
        }

        try {
            coordinators.execute {
                val answer = try {
                    runCatching { collectPrices(search) }
                } finally {
                    slots.release()
                }
                finish(answer)
            }
        } catch (error: RuntimeException) {
            slots.release()
            throw error
        }
    }

    private fun collectPrices(search: Search): Answer {
        val cutoff = prices.cutoff(search)
        val keys = search.priceKeys().toList()
        // Каждый get ждёт до общего cutoff и отправляет CANCEL до возврата по таймауту.
        val replies = requests.invokeAll(
            keys.map { key ->
                Callable { prices.get(key, search.id(), cutoff) }
            }
        )
        val byKey = keys.withIndex()
            .associate { [index, key] -> key to replies[index].get() }
        return search.answerFrom(byKey::getValue)
    }

    override fun close() {
        coordinators.close()
        requests.close()
    }
}
