package top.xvii.zheguang.encoding

import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.CancellationException
import java.util.concurrent.atomic.AtomicReference

/** 每份产物独立使用；允许任意线程取消，提交开始后由发布线程独占收尾。 */
internal class PublicationGuard {
    private enum class Phase { WRITING, CANCELLED, COMMITTING }
    private val phase = AtomicReference(Phase.WRITING)

    fun cancel(): Boolean = phase.compareAndSet(Phase.WRITING, Phase.CANCELLED)

    fun checkActive() {
        if (phase.get() == Phase.CANCELLED) throw CancellationException("已取消")
    }

    fun <T> commit(action: () -> T): T {
        if (!phase.compareAndSet(Phase.WRITING, Phase.COMMITTING)) {
            checkActive()
            error("输出已提交")
        }
        return action()
    }
}

/** 仅持有本次创建的目标；复制、发布和清理均在调用方的 IO 线程执行。 */
internal interface PendingPublication<T> {
    fun open(): OutputStream
    fun commit(): T
    fun discard()
}

/** 将已探测的输入复制到新建目标。成功关闭流并核对字节数后提交，失败时撤销该目标。 */
internal fun <T> publishVerified(
    openInput: () -> InputStream,
    expectedBytes: Long,
    destination: PendingPublication<T>,
    guard: PublicationGuard
): T {
    try {
        guard.checkActive()
        if (expectedBytes <= 0) throw IOException("暂存成片为空")
        var copied = 0L
        openInput().use { input ->
            destination.open().buffered().use { output ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    guard.checkActive()
                    val count = input.read(buffer)
                    if (count < 0) break
                    output.write(buffer, 0, count)
                    copied += count
                }
            }
        }
        if (copied != expectedBytes) throw IOException("输出长度不符：应为 $expectedBytes 字节，实际 $copied 字节")
        return guard.commit(destination::commit)
    } catch (error: Throwable) {
        try {
            destination.discard()
        } catch (cleanup: Exception) {
            error.addSuppressed(cleanup)
        }
        throw error
    }
}
