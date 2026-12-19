@file:JvmName("StudentWorker")


private const val BOOKS_CATEGORY = "books"
private const val TOYS_CATEGORY = "toys"
private const val ELECTRONICS_CATEGORY = "electronics"
private const val GROCERIES_CATEGORY = "groceries"
private const val CLOTHING_CATEGORY = "clothing"
private const val HOME_CATEGORY = "home"
private const val SPORTS_CATEGORY = "sports"
private const val BEAUTY_CATEGORY = "beauty"
private const val GAMES_CATEGORY = "games"
private const val MUSIC_CATEGORY = "music"
private const val TOOLS_CATEGORY = "tools"
private const val SHOES_CATEGORY = "shoes"
private const val FOOD_CATEGORY = "food"
private const val SPORT_CATEGORY = "sport"
private const val BATCH_LIMIT: Int = 256
private const val BROKER_READ_SLEEP_MILLIS: Long = 5

private enum class Category {
    BOOKS, TOYS, ELECTRONICS, GROCERIES, CLOTHING, HOME, SPORTS, BEAUTY,
    GAMES, MUSIC, TOOLS, SHOES, FOOD, SPORT;

    override fun toString(): String {
        return when (this) {
            BOOKS -> BOOKS_CATEGORY
            TOYS -> TOYS_CATEGORY
            ELECTRONICS -> ELECTRONICS_CATEGORY
            GROCERIES -> GROCERIES_CATEGORY
            CLOTHING -> CLOTHING_CATEGORY
            HOME -> HOME_CATEGORY
            SPORTS -> SPORTS_CATEGORY
            BEAUTY -> BEAUTY_CATEGORY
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
    require(level in 1..4) { "supported levels are 1..4" }
    val sums = hashMapOf<Category, Long>()

    for (row in chunk.rows) {
        (val orderId, val category, val amount, val status) = row.toOrderOrNull() ?: run {
            broker.dlq(row)
            continue
        }
        if (status != Status.PAID) continue

        if (level == 1) {
            broker.append(partition(category, partitions), orderId, category.toString(), amount)
        } else {
            sums.merge(category, amount, Long::plus)
        }
    }

    for ([category, total] in sums) {
        broker.append(
            partition(category, partitions),
            "${chunk.id}:$category",
            category.toString(),
            total
        )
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
    val seenKeys = hashSetOf<String>()
    when (level) {
        in 1..4 -> {
            var offset = broker.offset(partition)
            while (true) {
                val records = broker.readBatch(partition, offset)
                if (records.isEmpty()) break

                for (record in records) {
                    if (level != 4 || seenKeys.add(record.key)) {
                        results.merge(record.category, record.value, Long::plus)
                    }
                    offset = record.offset + 1
                }
                broker.commit(partition, offset)
            }
        }

        else -> throw IllegalArgumentException("supported levels are 1..4")
    }
    for ([category, total] in results) {
        if (total != 0L) broker.result(partition, category, total)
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
    ELECTRONICS_CATEGORY -> Category.ELECTRONICS
    GROCERIES_CATEGORY -> Category.GROCERIES
    CLOTHING_CATEGORY -> Category.CLOTHING
    HOME_CATEGORY -> Category.HOME
    SPORTS_CATEGORY -> Category.SPORTS
    BEAUTY_CATEGORY -> Category.BEAUTY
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
