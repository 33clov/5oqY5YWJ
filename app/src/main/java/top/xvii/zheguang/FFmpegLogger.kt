package top.xvii.zheguang

import android.content.Context
import android.util.Log
import top.xvii.zheguang.ffmpeg.LogSanitizer
import top.xvii.zheguang.logging.FileLogger

/**
 * FFmpeg 工具日志管理类
 * 统一管理所有日志输出，支持 Logcat + 文件日志
 *
 * 安全特性：
 *   - 生产环境自动禁用DEBUG/INFO级别日志
 *   - 敏感路径自动脱敏处理
 *   - 支持运行时动态调整日志级别
 *   - 双重输出：Logcat（调试）+ 文件（持久化）
 *
 * 使用方式：
 *   FFmpegLogger.initialize(context)  // 在 Application.onCreate 或 MainActivity.onCreate 中调用
 *   FFmpegLogger.d("调试信息")
 *   FFmpegLogger.e("错误信息", exception)
 *
 * Agent 过滤命令：
 *   adb logcat -s Zheguang:E        # 只看错误
 *   adb logcat -s Zheguang:V -t 100 # 最近100条
 */
object FFmpegLogger {
    private const val TAG = "Zheguang"
    
    /**
     * 是否为 debug 构建。
     *
     * 直接引用与本类同模块、同包（namespace = top.xvii.zheguang）生成的 [BuildConfig]，
     * 编译期即可取到 [BuildConfig.DEBUG]，不做任何反射、不调用任何平台 API。
     *
     * 历史实现曾用 `Class.forName("${packageName}.BuildConfig")` 反射读取，而
     * `Class#getPackageName()` 需要 API 31：在 API 24~30 设备上反射取方法抛
     * `NoSuchMethodError`（`LinkageError` → `Error`，**不是** `Exception`），
     * 被外层 `catch (e: Exception)` 漏掉，导致本对象的静态初始化直接崩溃
     * （`logLevel` 的初始值即读取它），表现为应用在 Android 7.0~11 启动即崩。
     *
     * 现改为编译期常量引用：该路径不含平台 API 调用，因此不受 minSdk 影响；
     * R8 会保留被直接引用的 `DEBUG` 字段，也不存在按字符串名反射的脆弱性。
     */
    private val isDebug: Boolean = BuildConfig.DEBUG
    
    // 日志级别：VERBOSE=0, DEBUG=1, INFO=2, WARN=3, ERROR=4, NONE=5
    private var logLevel: Int = if (isDebug) 0 else 3 // 生产环境只输出WARN及以上
    
    // 是否已初始化文件日志
    private var fileLoggingEnabled: Boolean = false
    
    // 敏感路径关键词
    private val sensitivePatterns = listOf(
        "/storage/emulated/0/",
        "/sdcard/",
        "/data/data/",
        "content://",
        "file://",
        "saf:"
    )

    /**
     * 初始化文件日志系统
     * 应在 Application.onCreate() 或 MainActivity.onCreate() 中调用
     *
     * @param context Android上下文
     * @param enableFileLogging 是否启用文件日志（默认true）
     */
    fun initialize(context: Context, enableFileLogging: Boolean = true) {
        if (enableFileLogging) {
            val config = FileLogger.Config(
                minLevel = if (isDebug) FileLogger.LogLevel.DEBUG else FileLogger.LogLevel.INFO,
                enableConsoleOutput = false, // 已经有Logcat输出，避免重复
                enableFileOutput = true
            )
            FileLogger.initialize(context, config)
            fileLoggingEnabled = true
            Log.i(TAG, "文件日志系统已初始化")
        }
    }

    /**
     * 设置日志级别
     * @param level 0=VERBOSE, 1=DEBUG, 2=INFO, 3=WARN, 4=ERROR, 5=NONE
     */
    fun setLogLevel(level: Int) {
        logLevel = level.coerceIn(0, 5)
    }

    /**
     * 脱敏处理：替换敏感路径为占位符
     */
    private fun sanitize(message: String): String {
        return LogSanitizer.sanitize(message)
    }

    fun d(message: String) {
        if (logLevel <= 1) {
            val sanitized = sanitize(message)
            Log.d(TAG, "[DEBUG] $sanitized")
            if (fileLoggingEnabled) {
                FileLogger.d(sanitized, mapOf("category" to "general"))
            }
        }
    }

    fun i(message: String) {
        if (logLevel <= 2) {
            val sanitized = sanitize(message)
            Log.i(TAG, "[INFO] $sanitized")
            if (fileLoggingEnabled) {
                FileLogger.i(sanitized, mapOf("category" to "general"))
            }
        }
    }

    fun w(message: String) {
        if (logLevel <= 3) {
            val sanitized = sanitize(message)
            Log.w(TAG, "[WARN] $sanitized")
            if (fileLoggingEnabled) {
                FileLogger.w(sanitized, mapOf("category" to "general"))
            }
        }
    }

    fun e(message: String, throwable: Throwable? = null) {
        if (logLevel <= 4) {
            val sanitized = sanitize(message)
            if (throwable != null) {
                Log.e(TAG, "[ERROR] $sanitized", throwable)
            } else {
                Log.e(TAG, "[ERROR] $sanitized")
            }
            if (fileLoggingEnabled) {
                FileLogger.e(sanitized, throwable, mapOf("category" to "general"))
            }
        }
    }

    fun ffmpeg(message: String) {
        if (logLevel <= 1) {
            val sanitized = sanitize(message)
            Log.d(TAG, "[FFMPEG] $sanitized")
            if (fileLoggingEnabled) {
                FileLogger.ffmpeg(sanitized)
            }
        }
    }

    fun ffmpegError(message: String) {
        if (logLevel <= 4) {
            val sanitized = sanitize(message)
            Log.e(TAG, "[FFMPEG_ERROR] $sanitized")
            if (fileLoggingEnabled) {
                FileLogger.ffmpegError(sanitized)
            }
        }
    }

    fun file(message: String) {
        if (logLevel <= 1) {
            val sanitized = sanitize(message)
            Log.d(TAG, "[FILE] $sanitized")
            if (fileLoggingEnabled) {
                FileLogger.file(sanitized)
            }
        }
    }

    fun fileError(message: String, throwable: Throwable? = null) {
        if (logLevel <= 4) {
            val sanitized = sanitize(message)
            if (throwable != null) {
                Log.e(TAG, "[FILE_ERROR] $sanitized", throwable)
            } else {
                Log.e(TAG, "[FILE_ERROR] $sanitized")
            }
            if (fileLoggingEnabled) {
                FileLogger.fileError(sanitized, throwable)
            }
        }
    }

    fun system(message: String) {
        if (logLevel <= 2) {
            val sanitized = sanitize(message)
            Log.i(TAG, "[SYSTEM] $sanitized")
            if (fileLoggingEnabled) {
                FileLogger.system(sanitized)
            }
        }
    }

    /**
     * 获取日志文件列表
     */
    fun getLogFiles(): List<java.io.File> {
        return if (fileLoggingEnabled) {
            FileLogger.getLogFiles()
        } else {
            emptyList()
        }
    }

    /**
     * 获取日志目录
     */
    fun getLogDirectory(): java.io.File? {
        return if (fileLoggingEnabled) {
            FileLogger.getLogDirectory()
        } else {
            null
        }
    }

    /**
     * 清除所有日志文件
     */
    fun clearFileLogs() {
        if (fileLoggingEnabled) {
            FileLogger.clearLogs()
        }
    }

    /**
     * 导出日志到指定目录
     */
    fun exportLogs(targetDir: java.io.File): List<java.io.File> {
        return if (fileLoggingEnabled) {
            FileLogger.exportLogs(targetDir)
        } else {
            emptyList()
        }
    }

    /**
     * 检查文件日志是否已启用
     */
    fun isFileLoggingEnabled(): Boolean = fileLoggingEnabled
}
