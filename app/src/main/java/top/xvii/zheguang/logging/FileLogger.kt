package top.xvii.zheguang.logging

import android.content.Context
import android.os.Build
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import top.xvii.zheguang.ffmpeg.LogSanitizer
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.io.File
import java.io.FileWriter
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * 文件日志记录器
 * 支持结构化JSON日志、日志轮转、异步写入
 *
 * 功能特性：
 * - JSON Lines格式（每行一个JSON对象）
 * - 基于文件大小的自动轮转（默认10MB/文件，最多7个文件）
 * - 异步写入，不阻塞主线程
 * - 支持日志级别过滤
 * - 自动收集设备信息
 * - 支持日志导出
 *
 * 使用方式：
 *   FileLogger.initialize(context)
 *   FileLogger.d("调试信息", mapOf("key" to "value"))
 *   FileLogger.e("错误信息", exception, mapOf("context" to "details"))
 */
object FileLogger {
    private const val TAG = "FileLogger"
    private const val LOG_DIR = "logs"
    private const val LOG_FILE_PREFIX = "app_log"
    private const val LOG_FILE_EXTENSION = ".jsonl"
    private const val DEFAULT_MAX_FILE_SIZE = 10 * 1024 * 1024L // 10MB
    private const val DEFAULT_MAX_FILE_COUNT = 7
    private const val DEFAULT_MAX_TOTAL_SIZE = 50 * 1024 * 1024L // 50MB

    // 日志级别
    enum class LogLevel(val value: Int, val label: String) {
        VERBOSE(0, "VERBOSE"),
        DEBUG(1, "DEBUG"),
        INFO(2, "INFO"),
        WARN(3, "WARN"),
        ERROR(4, "ERROR"),
        NONE(5, "NONE")
    }

    // 日志条目数据类
    data class LogEntry(
        val timestamp: Long = System.currentTimeMillis(),
        val level: LogLevel,
        val tag: String,
        val message: String,
        val throwable: Throwable? = null,
        val extra: Map<String, Any?>? = null,
        val thread: String = Thread.currentThread().name,
        val sessionId: String? = null
    )

    // 配置数据类
    data class Config(
        val maxFileSize: Long = DEFAULT_MAX_FILE_SIZE,
        val maxFileCount: Int = DEFAULT_MAX_FILE_COUNT,
        val maxTotalSize: Long = DEFAULT_MAX_TOTAL_SIZE,
        val minLevel: LogLevel = LogLevel.DEBUG,
        val enableConsoleOutput: Boolean = true,
        val enableFileOutput: Boolean = true,
        val dateFormat: SimpleDateFormat = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.getDefault())
    )

    private var context: Context? = null
    private var config: Config = Config()
    private var logDir: File? = null
    private var currentLogFile: File? = null
    private var currentFileSize: AtomicLong = AtomicLong(0)
    private var isInitialized: AtomicBoolean = AtomicBoolean(false)
    private val logQueue = ConcurrentLinkedQueue<LogEntry>()
    private val mutex = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    // 设备信息缓存
    private var deviceInfo: Map<String, String> = emptyMap()

    /**
     * 初始化文件日志记录器
     * @param context Android上下文
     * @param config 日志配置
     */
    fun initialize(context: Context, config: Config = Config()) {
        this.context = context.applicationContext
        this.config = config

        // 收集设备信息
        deviceInfo = collectDeviceInfo()

        // 创建日志目录
        logDir = File(context.filesDir, LOG_DIR).also { dir ->
            if (!dir.exists()) {
                dir.mkdirs()
            }
        }

        // 查找或创建当前日志文件
        setupCurrentLogFile()

        // 启动异步写入
        startAsyncWriter()

        isInitialized.set(true)
        Log.d(TAG, "FileLogger initialized, log dir: ${logDir?.absolutePath}")
    }

    /**
     * 收集设备信息
     */
    private fun collectDeviceInfo(): Map<String, String> {
        return mapOf(
            "device" to Build.DEVICE,
            "model" to Build.MODEL,
            "manufacturer" to Build.MANUFACTURER,
            "sdk_int" to Build.VERSION.SDK_INT.toString(),
            "release" to Build.VERSION.RELEASE,
            "app_version" to getAppVersion(),
            "build_type" to getBuildType()
        )
    }

    /**
     * 获取应用版本
     */
    private fun getAppVersion(): String {
        return try {
            val packageInfo = context?.packageManager?.getPackageInfo(context?.packageName ?: "", 0)
            packageInfo?.versionName ?: "unknown"
        } catch (e: Exception) {
            "unknown"
        }
    }

    /**
     * 获取构建类型
     */
    private fun getBuildType(): String {
        return try {
            val buildConfigClass = Class.forName("${context?.packageName}.BuildConfig")
            val debugField = buildConfigClass.getField("DEBUG")
            if (debugField.getBoolean(null)) "debug" else "release"
        } catch (e: Exception) {
            "unknown"
        }
    }

    /**
     * 设置当前日志文件
     */
    private fun setupCurrentLogFile() {
        val files = getAllLogFiles().sortedByDescending { it.lastModified() }
        currentLogFile = files.firstOrNull()?.let { file ->
            if (file.length() < config.maxFileSize) {
                currentFileSize.set(file.length())
                file
            } else {
                createNewLogFile()
            }
        } ?: createNewLogFile()
    }

    /**
     * 创建新的日志文件
     */
    private fun createNewLogFile(): File {
        val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(Date())
        val file = File(logDir, "${LOG_FILE_PREFIX}_$timestamp$LOG_FILE_EXTENSION")
        file.createNewFile()
        currentFileSize.set(0)

        // 写入文件头（设备信息）
        writeHeader(file)

        return file
    }

    /**
     * 写入日志文件头
     */
    private fun writeHeader(file: File) {
        try {
            val header = JSONObject().apply {
                put("type", "header")
                put("timestamp", System.currentTimeMillis())
                put("device_info", JSONObject(deviceInfo))
            }
            FileWriter(file, true).use { writer ->
                writer.append(header.toString())
                writer.append("\n")
            }
        } catch (e: IOException) {
            Log.e(TAG, "Failed to write log header", e)
        }
    }

    /**
     * 获取所有日志文件（内部使用）
     */
    private fun getAllLogFiles(): List<File> {
        return logDir?.listFiles { file ->
            file.isFile && file.name.startsWith(LOG_FILE_PREFIX) && file.name.endsWith(LOG_FILE_EXTENSION)
        }?.toList() ?: emptyList()
    }

    /**
     * 启动异步写入器
     */
    private fun startAsyncWriter() {
        scope.launch {
            while (true) {
                try {
                    writeQueuedLogs()
                    cleanupOldLogs()
                    kotlinx.coroutines.delay(1000) // 每秒检查一次
                } catch (e: Exception) {
                    Log.e(TAG, "Error in async writer", e)
                }
            }
        }
    }

    /**
     * 写入队列中的日志
     */
    private suspend fun writeQueuedLogs() {
        if (logQueue.isEmpty()) return

        mutex.withLock {
            val file = currentLogFile ?: return
            val entries = mutableListOf<LogEntry>()

            // 批量取出日志条目
            while (logQueue.isNotEmpty()) {
                logQueue.poll()?.let { entries.add(it) }
            }

            if (entries.isEmpty()) return

            try {
                FileWriter(file, true).use { writer ->
                    for (entry in entries) {
                        val json = formatLogEntry(entry)
                        writer.append(json)
                        writer.append("\n")
                        currentFileSize.addAndGet(json.length.toLong() + 1) // +1 for newline
                    }
                }

                // 检查是否需要轮转
                if (currentFileSize.get() >= config.maxFileSize) {
                    rotateLogFile()
                } else {
                    // 无需轮转
                }
            } catch (e: IOException) {
                Log.e(TAG, "Failed to write logs to file", e)
            }
        }
    }

    /**
     * 格式化日志条目为JSON
     */
    private fun formatLogEntry(entry: LogEntry): String {
        return try {
            JSONObject().apply {
                put("timestamp", entry.timestamp)
                put("level", entry.level.label)
                put("tag", entry.tag)
                put("message", entry.message)
                put("thread", entry.thread)
                entry.sessionId?.let { put("session_id", it) }
                entry.throwable?.let { throwable ->
                    put("exception", JSONObject().apply {
                        put("type", throwable.javaClass.simpleName)
                        put("message", throwable.message)
                        put("stacktrace", throwable.stackTraceToString())
                    })
                }
                entry.extra?.let { extra ->
                    put("extra", JSONObject(extra))
                }
            }.toString()
        } catch (e: Exception) {
            // 如果JSON格式化失败，使用简单格式
            "{\"timestamp\":${entry.timestamp},\"level\":\"${entry.level.label}\",\"message\":\"${entry.message.replace("\"", "\\\"")}\"}"
        }
    }

    /**
     * 轮转日志文件
     */
    private suspend fun rotateLogFile() {
        mutex.withLock {
            // 关闭当前文件
            currentLogFile = null

            // 清理旧文件
            cleanupOldLogs()

            // 创建新文件
            currentLogFile = createNewLogFile()
        }
    }

    /**
     * 清理旧日志文件
     */
    private fun cleanupOldLogs() {
        val files = getAllLogFiles().sortedByDescending { it.lastModified() }
        var totalSize = files.sumOf { it.length() }

        // 删除超过数量限制的文件
        if (files.size > config.maxFileCount) {
            files.drop(config.maxFileCount).forEach { file ->
                totalSize -= file.length()
                file.delete()
            }
        }

        // 删除超过总大小限制的文件
        val remainingFiles = getAllLogFiles().sortedByDescending { it.lastModified() }
        for (file in remainingFiles) {
            if (totalSize <= config.maxTotalSize) break
            totalSize -= file.length()
            file.delete()
        }
    }

    /**
     * 记录日志
     */
    private fun log(level: LogLevel, tag: String, message: String, throwable: Throwable? = null, extra: Map<String, Any?>? = null) {
        if (!isInitialized.get()) {
            Log.w(TAG, "FileLogger not initialized, falling back to Logcat")
            Log.d(tag, message)
            return
        }

        if (level.value < config.minLevel.value) return

        val entry = LogEntry(
            level = level,
            tag = tag,
            message = message,
            throwable = throwable,
            extra = extra
        )

        if (config.enableConsoleOutput) {
            logToConsole(entry)
        }

        if (config.enableFileOutput) {
            logQueue.offer(entry)
        }
    }

    /**
     * 输出到控制台（Logcat）
     */
    private fun logToConsole(entry: LogEntry) {
        val sanitizedMessage = sanitizeMessage(entry.message)
        when (entry.level) {
            LogLevel.VERBOSE -> Log.v(entry.tag, sanitizedMessage)
            LogLevel.DEBUG -> Log.d(entry.tag, sanitizedMessage)
            LogLevel.INFO -> Log.i(entry.tag, sanitizedMessage)
            LogLevel.WARN -> Log.w(entry.tag, sanitizedMessage)
            LogLevel.ERROR -> {
                if (entry.throwable != null) {
                    Log.e(entry.tag, sanitizedMessage, entry.throwable)
                } else {
                    Log.e(entry.tag, sanitizedMessage)
                }
            }
            LogLevel.NONE -> { /* 不输出 */ }
        }
    }

    /**
     * 消息脱敏处理
     */
    private fun sanitizeMessage(message: String): String {
        return LogSanitizer.sanitize(message)
    }

    // ==================== 公共API方法 ====================

    fun v(message: String, extra: Map<String, Any?>? = null) {
        log(LogLevel.VERBOSE, "Zheguang", message, extra = extra)
    }

    fun d(message: String, extra: Map<String, Any?>? = null) {
        log(LogLevel.DEBUG, "Zheguang", message, extra = extra)
    }

    fun i(message: String, extra: Map<String, Any?>? = null) {
        log(LogLevel.INFO, "Zheguang", message, extra = extra)
    }

    fun w(message: String, extra: Map<String, Any?>? = null) {
        log(LogLevel.WARN, "Zheguang", message, extra = extra)
    }

    fun e(message: String, throwable: Throwable? = null, extra: Map<String, Any?>? = null) {
        log(LogLevel.ERROR, "Zheguang", message, throwable, extra)
    }

    fun ffmpeg(message: String, extra: Map<String, Any?>? = null) {
        log(LogLevel.DEBUG, "Zheguang", message, extra = extra?.plus("category" to "ffmpeg"))
    }

    fun ffmpegError(message: String, throwable: Throwable? = null, extra: Map<String, Any?>? = null) {
        log(LogLevel.ERROR, "Zheguang", message, throwable, extra?.plus("category" to "ffmpeg"))
    }

    fun file(message: String, extra: Map<String, Any?>? = null) {
        log(LogLevel.DEBUG, "Zheguang", message, extra = extra?.plus("category" to "file"))
    }

    fun fileError(message: String, throwable: Throwable? = null, extra: Map<String, Any?>? = null) {
        log(LogLevel.ERROR, "Zheguang", message, throwable, extra?.plus("category" to "file"))
    }

    fun system(message: String, extra: Map<String, Any?>? = null) {
        log(LogLevel.INFO, "Zheguang", message, extra = extra?.plus("category" to "system"))
    }

    /**
     * 设置日志级别
     */
    fun setLogLevel(level: LogLevel) {
        config = config.copy(minLevel = level)
    }

    /**
     * 获取日志文件列表
     */
    fun getLogFiles(): List<File> {
        return if (isInitialized.get()) {
            getAllLogFiles().sortedByDescending { it.lastModified() }
        } else {
            emptyList()
        }
    }

    /**
     * 获取日志目录
     */
    fun getLogDirectory(): File? {
        return logDir
    }

    /**
     * 清除所有日志文件
     */
    fun clearLogs() {
        logQueue.clear()
        getLogFiles().forEach { it.delete() }
        currentLogFile = createNewLogFile()
    }

    /**
     * 导出日志到指定目录
     * @param targetDir 目标目录
     * @return 导出的文件列表
     */
    fun exportLogs(targetDir: File): List<File> {
        val exportedFiles = mutableListOf<File>()
        getLogFiles().forEach { sourceFile ->
            val targetFile = File(targetDir, sourceFile.name)
            sourceFile.copyTo(targetFile, overwrite = true)
            exportedFiles.add(targetFile)
        }
        return exportedFiles
    }

    /**
     * 检查是否已初始化
     */
    fun isInitialized(): Boolean = isInitialized.get()
}