@file:JvmName("StudentWorker")


private const val BOOKS_CATEGORY = "books"
private const val TOYS_CATEGORY = "toys"
private const val GAMES_CATEGORY = "games"
private const val MUSIC_CATEGORY = "music"
private const val TOOLS_CATEGORY = "tools"
private const val SHOES_CATEGORY = "shoes"
private const val FOOD_CATEGORY = "food"
private const val SPORT_CATEGORY = "sport"
private const val BATCH_LIMIT: Int = 256
private const val BROKER_READ_SLEEP_MILLIS: Long = 5

private enum class Category {
    BOOKS, TOYS, GAMES, MUSIC, TOOLS, SHOES, FOOD, SPORT;

    override fun toString(): String {
        return when (this) {
            BOOKS -> BOOKS_CATEGORY
            TOYS -> TOYS_CATEGORY
            GAMES -> GAMES_CATEGORY
            MUSIC -> MUSIC_CATEGORY
            TOOLS -> TOOLS_CATEGORY
            SHOES -> SHOES_CATEGORY
            FOOD -> FOOD_CATEGORY
            SPORT -> SPORT_CATEGORY
        }
    }
}

private enum class Status {
    PAID, PENDING, CANCELLED
}

private data class Order(
    val orderId: String,
    val category: Category,
    val amount: Long,
    val status: Status,
)

private fun partition(category: Category, partitions: Int): Int = category.ordinal % partitions
private fun partition(category: String, partitions: Int): Int = partition(category.toCategoryOrNull()!!, partitions)

@Throws(Exception::class)
internal fun map(chunk: Broker.Chunk, partitions: Int, level: Int, broker: Broker) {
    when (level) {
        1 -> {
            for (row in chunk.rows) {
                (val orderId, val category, val amount, val status) = row.toOrderOrNull() ?: run {
                    broker.dlq(row)
                    continue
                }
                if (status != Status.PAID) continue
                broker.append(partition(category, partitions), orderId, category.toString(), amount)
            }
        }

        else -> throw IllegalArgumentException("level should be in 1..4")
    }
    broker.ack(chunk.tag)
}

private fun Broker.readBatch(part: Int, offset: Int): List<Broker.Record> {
    while (true) {
        val result = read(part, offset, BATCH_LIMIT)
        return when (result.state) {
            Broker.State.RECORDS -> result.records
            Broker.State.WAIT -> {
                Thread.sleep(BROKER_READ_SLEEP_MILLIS)
                continue
            }
            Broker.State.EOF -> listOf()
        }
    }
}

@Throws(Exception::class)
internal fun reduce(partition: Int, level: Int, broker: Broker) {
    val results: MutableMap<String, Long> = hashMapOf()
    when (level) {
        1 -> {
            val offset = broker.offset(partition)
            val records = broker.readBatch(partition, offset)
            for (record in records) {
                results.merge(record.category, record.value, Long::plus)
                broker.commit(partition, record.offset + 1)
            }
        }

        else -> throw IllegalArgumentException("level should be in 1..4")
    }
    for ([category, total] in results) {
        broker.result(partition, category, total)
    }
}

private fun String.toOrderOrNull(): Order? {
    val fields = split(',', limit = 5)
    if (fields.size != 4) return null

    val [orderId, rawCategory, rawAmount, rawStatus] = fields
    if (orderId.isBlank()) return null

    val category = rawCategory.toCategoryOrNull() ?: return null
    val amount = rawAmount.toLongOrNull()?.takeIf { it >= 0 } ?: return null
    val status = rawStatus.toStatusOrNull() ?: return null

    return Order(orderId, category, amount, status)
}

private fun String.toCategoryOrNull(): Category? = when (this) {
    BOOKS_CATEGORY -> Category.BOOKS
    TOYS_CATEGORY -> Category.TOYS
    GAMES_CATEGORY -> Category.GAMES
    MUSIC_CATEGORY -> Category.MUSIC
    TOOLS_CATEGORY -> Category.TOOLS
    SHOES_CATEGORY -> Category.SHOES
    FOOD_CATEGORY -> Category.FOOD
    SPORT_CATEGORY -> Category.SPORT
    else -> null
}

private fun String.toStatusOrNull(): Status? = when (this) {
    "PAID" -> Status.PAID
    "PENDING" -> Status.PENDING
    "CANCELLED" -> Status.CANCELLED
    else -> null
}
