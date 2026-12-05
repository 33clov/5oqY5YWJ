package top.xvii.zheguang.ffmpeg

import android.content.Context
import top.xvii.zheguang.encoding.SourceInfo
import top.xvii.zheguang.encoding.decodeProbeResult
import top.xvii.zheguang.encoding.probeArguments
import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.FFmpegKitConfig
import com.arthenica.ffmpegkit.Session
import com.arthenica.ffmpegkit.FFprobeKit
import com.arthenica.ffmpegkit.ReturnCode
import com.arthenica.ffmpegkit.Statistics
import com.arthenica.ffmpegkit.StatisticsCallback
import top.xvii.zheguang.FFmpegLogger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean

/**
 * FFmpeg管理类，负责执行FFmpeg命令和管理状态
 */
class FFmpegManager(private val context: Context) {
    
    companion object {
        private const val TAG = "Zheguang"
        private const val MAX_LOG_ENTRIES = 1000
    }
    
    // 命令/会话统一状态
    sealed class CommandState {
        object Idle : CommandState()
        object Binding : CommandState()       // 绑定中（选择文件）
        object Ready : CommandState()         // 就绪（所有文件已绑定）
        object Executing : CommandState()
        data class Success(val output: String) : CommandState()
        data class Error(val error: String) : CommandState()
        data class Progress(val time: Long, val speed: Double) : CommandState()
    }
    
    // 输出日志
    private val _outputLogs = MutableStateFlow<List<String>>(emptyList())
    val outputLogs: StateFlow<List<String>> = _outputLogs.asStateFlow()
    
    // 命令状态
    private val _commandState = MutableStateFlow<CommandState>(CommandState.Idle)
    val commandState: StateFlow<CommandState> = _commandState.asStateFlow()
    
    // 当前执行的会话（使用@Volatile确保线程安全）
    @Volatile
    private var currentSession: Session? = null
    
    // 是否正在执行（使用AtomicBoolean确保线程安全）
    private val isExecuting = AtomicBoolean(false)
    
    // 批量处理停止标志（使用AtomicBoolean确保线程安全）
    private val shouldStopBatch = AtomicBoolean(false)
    
    /**
     * 执行 FFmpeg 或 FFprobe 命令；内部切换 IO，完成后返回真实引擎会话。
     * @param command 完整的FFmpeg命令字符串
     * @param preserveLogs 批处理中保留前面文件的日志；总日志仍受容量上限约束。
     * @return 执行完成的会话，包含返回码和输出信息
     */
     suspend fun executeCommand(command: String, preserveLogs: Boolean = false): Session =
         executeArguments(CommandArguments.parse(command), preserveLogs)

    /** 执行含程序名的参数列表；内部切换 IO，绑定路径原样传入原生数组 API，返回真实会话。 */
    suspend fun executeArguments(arguments: List<String>, preserveLogs: Boolean = false): Session = withContext(Dispatchers.IO) {
        require(arguments.firstOrNull() in setOf("ffmpeg", "ffprobe")) { "命令必须以ffmpeg或ffprobe开头" }
        require(arguments.none { it.contains('\u0000') }) { "参数包含空字节" }
        val command = arguments.joinToString(" ", transform = CommandArguments::displayArgument)
        // 使用compareAndSet确保原子性，避免TOCTOU竞态条件
        if (!isExecuting.compareAndSet(false, true)) {
            addLog("错误：已有命令正在执行")
            throw IllegalStateException("已有命令正在执行")
        }
        val lease = CommandExecutionGate.tryAcquire() ?: run {
            isExecuting.set(false)
            throw IllegalStateException("已有处理任务正在执行，请完成或停止后重试")
        }
        var nativeStarted = false
        val nativeFinished = CompletableDeferred<Unit>()
        _commandState.value = CommandState.Executing
        if (!preserveLogs) {
            _outputLogs.value = emptyList()
            synchronized(logLock) { logBuffer.clear() }
        }
        
        try {
            addLog("执行命令: $command")
            addLog("=".repeat(50))
            
            val isProbe = arguments.first() == "ffprobe"
            val nativeArguments = arguments.drop(1).toTypedArray()
            val cleanCommand = command

            // 记录SAF参数格式（用于调试）
            if (cleanCommand.contains("saf:")) {
                addLog("检测到SAF参数")
                val safMatch = Regex("""saf:[^ ]+""").find(cleanCommand)
                safMatch?.let {
                    addLog("SAF参数: ${it.value}")
                }
            }
            
            // 验证命令格式（在清理后、执行前）
            // 注意：验证已在调用方完成，此处信任调用方的验证结果
            // 移除重复验证以避免创建新的 CommandTemplateEngine 实例
            
            // 使用suspendCancellableCoroutine等待异步执行完成
            suspendCancellableCoroutine<Session> { cont ->
                val complete: (Session) -> Unit = { session ->
                    val returnCode = session.returnCode
                    
                    // 等待一小段时间让所有日志回调处理完毕
                    // FFmpegKit 的日志回调和完成回调是异步的，完成回调触发时
                    // 可能还有日志回调正在排队，需要给它们时间写入缓冲区
                    Thread.sleep(200)
                    flushLogBuffer()
                    
                    if (ReturnCode.isSuccess(returnCode)) {
                        addLog("=".repeat(50))
                        addLog("命令执行成功")
                    } else if (ReturnCode.isCancel(returnCode)) {
                        addLog("=".repeat(50))
                        addLog("命令已取消")
                    } else {
                        addLog("=".repeat(50))
                        addLog("命令执行失败，返回码: $returnCode")
                        FFmpegLogger.ffmpegError("命令执行失败，返回码: $returnCode")

                        val failStackTrace = session.failStackTrace
                        if (!failStackTrace.isNullOrEmpty()) {
                            addLog("错误信息: $failStackTrace")
                            FFmpegLogger.ffmpegError("错误堆栈: $failStackTrace")
                        }
                    }
                    
                    // 再次刷新缓冲区，确保标记被添加到日志
                    flushLogBuffer()
                    
                    if (ReturnCode.isSuccess(returnCode)) {
                        _commandState.value = CommandState.Success("命令执行完成")
                    } else if (ReturnCode.isCancel(returnCode)) {
                        _commandState.value = CommandState.Error("命令已取消")
                    } else {
                        _commandState.value = CommandState.Error("命令执行失败，返回码: $returnCode")
                    }
                    
                    isExecuting.set(false)
                    currentSession = null
                    lease.close()
                    nativeFinished.complete(Unit)
                    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
                    cont.resume(session) { _ -> }
                }
                val session: Session = if (isProbe) {
                    // FFprobe 的 -o 原生状态会留在复用的线程上。每次文件报告使用独立线程。
                    if ("-o" in nativeArguments) {
                        val worker = java.util.concurrent.Executors.newSingleThreadExecutor()
                        try {
                            FFprobeKit.executeWithArgumentsAsync(nativeArguments, { complete(it) }, { addLog(it.message) }, worker)
                        } finally {
                            worker.shutdown()
                        }
                    } else FFprobeKit.executeWithArgumentsAsync(nativeArguments, { complete(it) }, { addLog(it.message) })
                } else {
                    FFmpegKit.executeWithArgumentsAsync(nativeArguments, { complete(it) }, { addLog(it.message) }, {
                        _commandState.value = CommandState.Progress(it.time.toLong(), it.speed)
                    })
                }

                nativeStarted = true
                currentSession = session
                
                // 处理协程取消
                cont.invokeOnCancellation {
                    FFmpegKit.cancel(session.sessionId)
                    addLog("正在停止命令...")
                }
            }
        } catch (cancelled: CancellationException) {
            // 原生写入退出后调用方才能清理工作目录或立即重试。
            if (nativeStarted) withContext(NonCancellable) { nativeFinished.await() } else {
                lease.close()
                isExecuting.set(false)
            }
            throw cancelled
        } catch (e: Exception) {
            if (!nativeStarted) lease.close()
            addLog("异常: ${e.message}")
            FFmpegLogger.e("执行命令时发生异常: ${e.message}", e)
            _commandState.value = CommandState.Error("执行异常: ${e.message}")
            isExecuting.set(false)
            currentSession = null
            throw e
        }
    }
    
    /**
     * 停止当前正在执行的命令
     */
    fun stopExecution() {
        if (isExecuting.get() || currentSession != null) {
            currentSession?.let { session ->
                FFmpegKit.cancel(session.sessionId)
                addLog("正在停止命令...")
            }
        }
    }
    
    /**
     * 停止批量处理（停止当前命令并设置标志阻止后续命令执行）
     */
    fun stopBatchExecution() {
        shouldStopBatch.set(true)
        stopExecution()
        addLog("正在停止批量处理...")
    }
    
    /**
     * 检查是否应该停止批量处理
     */
    fun shouldStopBatch(): Boolean {
        return shouldStopBatch.get()
    }
    
    /**
     * 重置批量处理停止标志（在开始新的批量处理前调用）
     */
    fun resetBatchStopFlag() {
        shouldStopBatch.set(false)
    }
    
    /**
     * 清除输出日志
     */
    fun clearLogs() {
        _outputLogs.value = emptyList()
        _commandState.value = CommandState.Idle
        synchronized(logLock) { logBuffer.clear() }
    }
    
    // 日志锁，确保addLog线程安全
    private val logLock = Any()
    
    // 日志行缓冲区：FFmpegKit 按片段发送输出，需要累积到完整行再添加
    private val logBuffer = StringBuilder()
    
    /**
     * 添加日志（线程安全版本）
     *
     * FFmpegKit 的日志回调按片段发送（非按行），单个片段可能只包含
     * 一个字符或半行内容。使用行缓冲累积片段，遇到 \n 才输出完整行。
     *
     * FFmpeg 原生输出混合使用 \r\n、\r、\n 作为换行符：
     * - 进度信息用 \r 实现行覆盖（终端效果）
     * - 日志信息用 \n 换行
     */
    fun addLog(message: String) {
        // 移除回车符，保留换行符
        val cleaned = message
            .replace("\r\n", "\n")
            .replace("\r", "")

        if (cleaned.isEmpty()) return

        synchronized(logLock) {
            logBuffer.append(cleaned)

            // 检查缓冲区是否包含完整行
            val bufferContent = logBuffer.toString()
            val lastNewline = bufferContent.lastIndexOf('\n')

            if (lastNewline >= 0) {
                // 提取完整行
                val completeLines = bufferContent.substring(0, lastNewline)
                val remaining = bufferContent.substring(lastNewline + 1)

                // 清空缓冲区，保留剩余部分
                logBuffer.clear()
                logBuffer.append(remaining)

                // 将完整行添加到日志
                val currentLogs = _outputLogs.value.toMutableList()
                for (line in completeLines.split("\n")) {
                    if (line.isBlank()) continue
                    currentLogs.add(line)
                    if (currentLogs.size > MAX_LOG_ENTRIES) {
                        currentLogs.removeAt(0)
                    }
                }
                _outputLogs.value = currentLogs
            }
            // 没有换行符时，继续累积在缓冲区中
        }

        // 输出到 Logcat，供 agent 诊断
        FFmpegLogger.ffmpeg(message)
    }
    
    /**
     * 刷新日志缓冲区，将剩余内容输出
     * 在命令执行完成时调用
     */
    private fun flushLogBuffer() {
        synchronized(logLock) {
            if (logBuffer.isNotEmpty()) {
                val remaining = logBuffer.toString().trim()
                logBuffer.clear()
                if (remaining.isNotBlank()) {
                    val currentLogs = _outputLogs.value.toMutableList()
                    currentLogs.add(remaining)
                    if (currentLogs.size > MAX_LOG_ENTRIES) {
                        currentLogs.removeAt(0)
                    }
                    _outputLogs.value = currentLogs
                }
            }
        }
    }
    
    /**
     * 获取FFmpeg版本信息
     */
    suspend fun getVersion(): String = withContext(Dispatchers.IO) {
        try {
            val session = FFmpegKit.execute("-version")
            val output = session.output
            output ?: "无法获取版本信息"
        } catch (e: Exception) {
            "获取版本信息失败: ${e.message}"
        }
    }
    
    /**
     * 获取支持的编解码器
     */
    suspend fun getCodecs(): String = withContext(Dispatchers.IO) {
        try {
            val session = FFmpegKit.execute("-codecs")
            val output = session.output
            output ?: "无法获取编解码器信息"
        } catch (e: Exception) {
            "获取编解码器信息失败: ${e.message}"
        }
    }
    
    /**
     * 获取支持的格式
     */
    suspend fun getFormats(): String = withContext(Dispatchers.IO) {
        try {
            val session = FFmpegKit.execute("-formats")
            val output = session.output
            output ?: "无法获取格式信息"
        } catch (e: Exception) {
            "获取格式信息失败: ${e.message}"
        }
    }
    
    /** 对已绑定的输入路径 [filePath] 探测轨道与开头的 64 个包，读取已出现的帧级 HDR 信息。
     * 在 IO 执行和解析；失败时分别抛出会话错误或源信息格式错误。支持协程取消。
     */
    suspend fun probeSource(filePath: String): SourceInfo = withContext(Dispatchers.IO) {
        suspend fun read(args: List<String>): SourceInfo {
            val session = executeArguments(listOf("ffprobe") + args)
            return decodeProbeResult(session.returnCode?.value, session.getAllLogsAsString(15_000))
        }
        // 先取所有轨道和时间戳，仅对含帧级侧数据的主视频读取完整字段。
        val overview = read(probeArguments(filePath, sampleFrames = true))
        if (overview.sideData.none { it.size == 1 && it["side_data_type"] != null }) return@withContext overview
        val details = read(listOf("-v", "error", "-select_streams", overview.videoIndex.toString(),
            "-read_intervals", "%+#8", "-show_streams", "-show_frames", "-show_entries",
            "frame=stream_index:frame_side_data", "-of", "json=compact=1", "-i", filePath))
        overview.copy(sideData = (details.sideData + overview.sideData).distinct())
    }

    /**
     * 获取媒体文件信息
     */
    suspend fun getMediaInfo(filePath: String): String = withContext(Dispatchers.IO) {
        try {
            val session = FFprobeKit.executeWithArguments(probeArguments(filePath, sampleFrames = false).toTypedArray())
            val output = session.output
            output ?: "无法获取媒体信息"
        } catch (e: Exception) {
            "获取媒体信息失败: ${e.message}"
        }
    }
    
    /**
     * 检查是否正在执行
     */
    fun isCurrentlyExecuting(): Boolean = isExecuting.get()
    
    /**
     * 释放资源
     */
    fun release() {
        stopExecution()
        FFmpegKitConfig.clearSessions()
    }
}
