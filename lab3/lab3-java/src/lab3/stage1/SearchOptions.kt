package lab3.stage1

import java.nio.file.Path
import kotlin.io.path.Path

internal data class SearchOptions(
    val dataDirectory: Path,
    val outputFile: Path?,
    val mode: SearchMode,
    val threads: Int,
    val chunkSize: Int,
    val connectionChunk: Int,
    val queryNumbers: List<Int>,
    val warmup: Int,
    val repeats: Int,
    val workFile: Path?,
) {
    companion object {
        fun parse(args: Array<String>): SearchOptions {
            val (flags, paths) = args.partition { it.startsWith("--") }
            require(paths.size <= 2) { "Usage: Stage1Kt [options] [data-directory] [output-file]" }
            val values = mutableMapOf<String, String>()
            for (flag in flags) {
                val [name, value] = flag.split('=', limit = 2).also {
                    require(it.size == 2 && it[1].isNotEmpty()) { "Expected --option=value: $flag" }
                }
                require(name in setOf("--mode", "--threads", "--chunk-size", "--connection-chunk", "--queries", "--warmup", "--repeat", "--work-file")) {
                    "Unknown option: $name"
                }
                require(values.putIfAbsent(name, value) == null) { "Duplicate option: $name" }
            }

            fun number(name: String, default: Int, minimum: Int = 1): Int {
                val text = values[name] ?: return default
                return requireNotNull(text.toIntOrNull()?.takeIf { it >= minimum }) { "$name must be >= $minimum" }
            }

            val mode = when (values["--mode"]) {
                null, "sequential" -> SearchMode.SEQUENTIAL
                "stream" -> SearchMode.STREAM
                "pool" -> SearchMode.POOL
                "pool-split" -> SearchMode.POOL_SPLIT
                else -> error("--mode must be sequential, stream, pool, or pool-split")
            }
            val queryNumbers = values["--queries"]?.split(',')?.map {
                requireNotNull(it.toIntOrNull()) { "Invalid query number: $it" }
            }.orEmpty()
            require(queryNumbers.distinct().size == queryNumbers.size) { "Duplicate query number" }

            return SearchOptions(
                dataDirectory = Path(paths.firstOrNull() ?: "../data"),
                outputFile = paths.getOrNull(1)?.let { Path(it) },
                mode = mode,
                threads = number("--threads", Runtime.getRuntime().availableProcessors()),
                chunkSize = number("--chunk-size", 1),
                connectionChunk = number("--connection-chunk", 128),
                queryNumbers = queryNumbers,
                warmup = number("--warmup", 0, minimum = 0),
                repeats = number("--repeat", 1),
                workFile = values["--work-file"]?.let { Path(it) },
            )
        }
    }
}
