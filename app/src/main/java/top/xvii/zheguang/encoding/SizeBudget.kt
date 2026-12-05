package top.xvii.zheguang.encoding

import java.math.BigInteger

private val millisecondsPerEightBits = BigInteger.valueOf(8000)
private val maxLong = BigInteger.valueOf(Long.MAX_VALUE)

private fun BigInteger.asByteCount(): Long? = takeIf { signum() >= 0 && this <= maxLong }?.toLong()

/** 按整片时长（毫秒）将目标字节扣除非视频字节后换算为 bit/s。输入无效、预算耗尽或超出 Long 时返回 null。任意线程可调用。 */
fun videoBudgetBps(targetBytes: Long, nonVideoBytes: Long, durationMs: Long): Long? {
    if (durationMs <= 0 || nonVideoBytes < 0 || targetBytes <= nonVideoBytes) return null
    return ((targetBytes - nonVideoBytes).toBigInteger() * millisecondsPerEightBits / durationMs.toBigInteger())
        .asByteCount()?.takeIf { it > 0 }
}

/** 将码率及毫秒时长换算成字节，逐轨向上取整。 */
private fun streamBytes(rate: Long, durationMs: Long): BigInteger =
    (rate.toBigInteger() * durationMs.toBigInteger() + millisecondsPerEightBits - BigInteger.ONE) / millisecondsPerEightBits

/** 估算保留音轨、字幕与封装开销（字节）。音轨传输出 bit/s，字幕传估计字节。null 表示某轨未知，调用方可改选已知 AAC 码率。任意线程可调用。 */
fun estimateNonVideoBytes(
    durationMs: Long,
    audioBitrates: List<Long?>,
    subtitleBytes: List<Long?>,
    containerBytes: Long
): Long? {
    if (durationMs <= 0 || containerBytes < 0) return null
    var total = containerBytes.toBigInteger()
    for (rate in audioBitrates) {
        if (rate == null || rate <= 0) return null
        total += streamBytes(rate, durationMs)
    }
    for (bytes in subtitleBytes) {
        if (bytes == null || bytes < 0) return null
        total += bytes.toBigInteger()
    }
    return total.asByteCount()
}

/** 按整片时长（毫秒）、视频 bit/s 和非视频字节反算总字节；无效或溢出返回 null。任意线程可调用。 */
fun estimatedOutputBytes(videoBitrate: Long, nonVideoBytes: Long, durationMs: Long): Long? {
    if (durationMs <= 0 || videoBitrate <= 0 || nonVideoBytes < 0) return null
    return (streamBytes(videoBitrate, durationMs) + nonVideoBytes.toBigInteger()).asByteCount()
}
