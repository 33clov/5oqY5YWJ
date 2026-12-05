package top.xvii.zheguang.encoding

/** 将源微秒时间戳变换为预览或整片的相对时间戳。CFR 的累进刻度由有理数计算。 */
internal class FrameTimeline(val startUs: Long, private val endUs: Long?, rate: String?) {
    private val parts = rate?.split('/')
    private val numerator = parts?.first()?.toLong() ?: 0L
    private val tickNumerator = (parts?.getOrNull(1)?.toLong() ?: 1L).toBigInteger() * 1_000_000.toBigInteger()
    private val tickDenominator = numerator.coerceAtLeast(1).toBigInteger()
    private var next = 0L
    private var previous = -1L

    fun accept(pts: Long): List<Long> {
        if (pts < startUs || (endUs != null && pts >= endUs) || pts <= previous) return emptyList()
        previous = pts
        return if (numerator == 0L) listOf(pts - startUs) else ticks(pts - startUs)
    }

    fun finish(endExclusive: Long): List<Long> =
        if (numerator == 0L || previous < 0) emptyList() else ticks(minOf(endUs ?: endExclusive, endExclusive) - startUs - 1)

    private fun ticks(limit: Long): List<Long> = buildList {
        val last = limit.toBigInteger()
        while (true) {
            val pts = next.toBigInteger() * tickNumerator / tickDenominator
            if (pts > last) break
            add(pts.toLong())
            next++
        }
    }
}
