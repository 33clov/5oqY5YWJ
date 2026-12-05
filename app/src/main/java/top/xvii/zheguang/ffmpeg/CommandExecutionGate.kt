package top.xvii.zheguang.ffmpeg

import java.util.concurrent.atomic.AtomicBoolean

/** 进程内 FFmpeg 执行互斥；快捷处理与高级命令共用，避免重复运行和 CPU 争用。 */
internal object CommandExecutionGate {
    private val busy = AtomicBoolean(false)

    /** 非阻塞获取执行权；任意线程调用，忙碌时返回 null，持有者须在原生任务退出后关闭。 */
    fun tryAcquire(): Lease? = if (busy.compareAndSet(false, true)) Lease() else null

    /** 可重复关闭的执行权；防止异常及回调重复释放其他任务的锁。 */
    class Lease internal constructor() : AutoCloseable {
        private val closed = AtomicBoolean(false)
        override fun close() { if (closed.compareAndSet(false, true)) busy.set(false) }
    }
}
