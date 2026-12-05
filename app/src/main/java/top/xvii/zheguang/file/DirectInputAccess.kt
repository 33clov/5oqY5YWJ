package top.xvii.zheguang.file

import java.io.File
import top.xvii.zheguang.FFmpegLogger

/** 实际打开验证直接读取能力；仅在 IO 调用，失败记录原因并让调用方保留原 URI。 */
internal fun canReadDirectInput(path: String): Boolean = try {
    val file = File(path)
    if (!file.isFile || !file.canRead()) false else {
        file.inputStream().use { it.read() }
        true
    }
} catch (error: Exception) {
    FFmpegLogger.e("无法直接读取输入：$path", error)
    false
}
