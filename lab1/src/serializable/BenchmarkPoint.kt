package serializable

import INDENT
import kotlinx.serialization.Serializable

@Serializable
data class BenchmarkPoint(
    val warmupOps: Double,
    val ops: DoubleArray,
    val finalExpectedCount: Long? = null,
    val finalActualCount: Long? = null,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (javaClass != other?.javaClass) return false

        other as BenchmarkPoint

        if (warmupOps != other.warmupOps) return false
        if (finalExpectedCount != other.finalExpectedCount) return false
        if (finalActualCount != other.finalActualCount) return false
        if (!ops.contentEquals(other.ops)) return false

        return true
    }

    override fun hashCode(): Int {
        var result = warmupOps.hashCode()
        result = 31 * result + ops.contentHashCode()
        result = 31 * result + (finalExpectedCount?.hashCode() ?: 0)
        result = 31 * result + (finalActualCount?.hashCode() ?: 0)
        return result
    }
    fun toPrettyString(title: String = "BenchmarkPoint", perLinePrefix: String = ""): String {
        val average = ops.average()
        val sorted = ops.sortedArray()
        val median = if (sorted.size % 2 == 0) {
            (sorted[sorted.size / 2 - 1] + sorted[sorted.size / 2]) / 2
        } else sorted[sorted.size / 2]
        return listOf(
            "median: ${median / 1000} million ops/s",
            "ops: ${ops.joinToString(prefix = "[", postfix = "]")}",
            "average: $average",
            "min: average + ${ops.min() - average}",
            "max: average + ${ops.max() - average}"
        ).joinToString(prefix = "$perLinePrefix$title:\n", separator = "") {
            "$perLinePrefix$INDENT$it\n"
        }
    }
}
