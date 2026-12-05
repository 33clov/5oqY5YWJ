package top.xvii.zheguang.encoding

import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.logging.Logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope

/** 试压区间采用源时间轴上的毫秒数。 */
internal data class PreviewRange(val startMs: Long, val durationMs: Long) {
    init { require(startMs >= 0 && durationMs > 0 && startMs <= Long.MAX_VALUE - durationMs) }
}

internal enum class ExportPhase { QUEUED, RESOLVING, ENCODING, VERIFYING, PUBLISHING, DONE, FAILED, CANCELLED }

/** 保留源、设置与实际计划的快照，使历史样片和重试独立于正在编辑的字段。 */
internal data class ExportUpdate<I, S, P>(
    val id: String, val input: I, val settings: S, val range: PreviewRange?,
    val phase: ExportPhase = ExportPhase.QUEUED, val plan: P? = null, val uri: String? = null,
    val message: String = "", val elapsedMs: Long = 0, val details: String = "", val encodedMs: Long? = null,
    val outputBytes: Long? = null
)

/** 协调器负责生命周期。实现方在 IO 线程按整片解析，编码阶段才接收试压区间。 */
internal interface ExportDriver<I, S, P> {
    suspend fun resolve(input: I, settings: S): P
    suspend fun encode(input: I, plan: P, range: PreviewRange?, work: File, report: (String, Long?) -> Unit): File
    suspend fun verify(input: I, plan: P, range: PreviewRange?, file: File)
    fun publish(input: I, plan: P, range: PreviewRange?, file: File, guard: PublicationGuard): String
}

/** 每批创建一个实例。调用方在 IO 上运行 [run]，任意线程可用 [cancel] 停止本批。 */
internal class ExportCoordinator<I, S, P>(private val root: File, private val driver: ExportDriver<I, S, P>) {
    private class Active(val guard: PublicationGuard, val job: Job)
    private var stopped = false
    private var active: Active? = null
    private val used = AtomicBoolean()

    @Synchronized
    fun cancel() {
        stopped = true
        active?.let { if (it.guard.cancel()) it.job.cancel() }
    }

    suspend fun run(inputs: List<I>, settings: S, range: PreviewRange?, update: (ExportUpdate<I, S, P>) -> Unit) {
        check(used.compareAndSet(false, true)) { "本批任务已执行" }
        val queue = inputs.map { ExportUpdate<I, S, P>(UUID.randomUUID().toString(), it, settings, range) }
        queue.forEach(update)
        for (item in queue) {
            supervisorScope {
                val guard = PublicationGuard()
                var finished = false
                val job = launch(start = CoroutineStart.LAZY) {
                    execute(item, guard, update)
                    finished = true
                }
                val dispatch = synchronized(this@ExportCoordinator) {
                    active = Active(guard, job)
                    !stopped
                }
                if (dispatch) job.start() else {
                    guard.cancel()
                    job.cancel()
                }
                try {
                    job.join()
                } finally {
                    synchronized(this@ExportCoordinator) { active = null }
                    if (!finished) update(item.copy(phase = ExportPhase.CANCELLED, message = "已取消"))
                }
            }
        }
    }

    private suspend fun execute(item: ExportUpdate<I, S, P>, guard: PublicationGuard, update: (ExportUpdate<I, S, P>) -> Unit) {
        val start = System.nanoTime()
        val work = File(root, item.id)
        var owned = false
        var state = item
        val reportLock = Any()
        var reporting = true
        var lastDetails = ""
        fun emit(phase: ExportPhase, message: String = "", uri: String? = null) {
            state = state.copy(phase = phase, message = message, uri = uri, details = synchronized(reportLock) { lastDetails },
                elapsedMs = (System.nanoTime() - start) / 1_000_000)
            update(state)
        }
        try {
            check(root.isDirectory || root.mkdirs()) { "无法创建任务目录" }
            check(work.mkdir()) { "无法创建独占暂存区" }
            owned = true
            emit(ExportPhase.RESOLVING)
            val plan = driver.resolve(item.input, item.settings)
            state = state.copy(plan = plan)
            guard.checkActive()
            emit(ExportPhase.ENCODING)
            val output = driver.encode(item.input, plan, item.range, work) { message, position ->
                synchronized(reportLock) {
                    if (reporting) {
                        lastDetails = message
                        update(item.copy(phase = ExportPhase.ENCODING, plan = plan, details = message,
                            elapsedMs = (System.nanoTime() - start) / 1_000_000, encodedMs = position))
                    }
                }
            }
            synchronized(reportLock) { reporting = false }
            guard.checkActive()
            check(output.isFile && output.canonicalFile.parentFile == work.canonicalFile && output.length() > 0) { "编码产物为空或路径无效" }
            emit(ExportPhase.VERIFYING)
            driver.verify(item.input, plan, item.range, output)
            guard.checkActive()
            emit(ExportPhase.PUBLISHING)
            val verifiedBytes = output.length()
            val uri = driver.publish(item.input, plan, item.range, output, guard)
            state = state.copy(outputBytes = verifiedBytes)
            emit(ExportPhase.DONE, uri = uri)
        } catch (e: CancellationException) {
            synchronized(reportLock) { reporting = false }
            emit(ExportPhase.CANCELLED, "已取消")
        } catch (e: Exception) {
            synchronized(reportLock) { reporting = false }
            Logger.getLogger("EncodingExport").log(java.util.logging.Level.WARNING, "导出失败 ${item.id}", e)
            val hint = when (state.phase) {
                ExportPhase.RESOLVING -> "无法准备源片或编码参数，请检查源片和设置。"
                ExportPhase.ENCODING -> "编码未完成，请查看详情与日志。"
                ExportPhase.VERIFYING -> "成片检查未通过，请查看详情与日志。"
                ExportPhase.PUBLISHING -> "无法保存视频，请检查存储空间和保存位置。"
                else -> "无法启动任务，请检查可用存储空间。"
            }
            synchronized(reportLock) { lastDetails = listOf(lastDetails, e.localizedMessage ?: e.javaClass.simpleName)
                .filter { it.isNotBlank() }.joinToString("\n") }
            emit(ExportPhase.FAILED, hint)
        } finally {
            synchronized(reportLock) { reporting = false }
            if (owned && !work.deleteRecursively()) Logger.getLogger("EncodingExport").warning("清理暂存区失败：$work")
        }
    }
}
