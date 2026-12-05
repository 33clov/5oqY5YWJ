package top.xvii.zheguang.encoding

import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** 管理应用私有目录中的一个预设文件 [file]，各预设分别命名。读写均自行切换至 IO。 */
class EncodingPresetStore(private val file: File) {
    @Serializable
    private data class Preset(val version: Int, val settings: EncodingSettings)

    private val format = Json { encodeDefaults = true }

    /** 将 [settings] 与版本写入同目录唯一临时文件，刷盘并替换目标。IO 失败向调用方抛出。 */
    suspend fun save(settings: EncodingSettings): Unit = withContext(Dispatchers.IO) {
        val data = format.encodeToString(Preset.serializer(), Preset(1, settings))
        val parent = requireNotNull(file.absoluteFile.parentFile)
        if (!parent.isDirectory && !parent.mkdirs() && !parent.isDirectory) throw IOException("无法创建预设目录")
        val pending = File.createTempFile("preset-", ".tmp", parent)
        try {
            pending.outputStream().use {
                it.write(data.toByteArray(Charsets.UTF_8))
                it.fd.sync()
            }
            // Android 同文件系统 rename(2) 可原子替换；Windows 本地 JVM 使用 NIO 原子替换。
            if (!pending.renameTo(file)) {
                if (File.separatorChar == '\\') {
                    replaceOnWindows(pending, file)
                } else {
                    throw IOException("无法替换预设文件")
                }
            }
        } finally {
            if (pending.exists() && !pending.delete()) pending.deleteOnExit()
        }
    }

    /** 从 [file] 读取当前版本的设置。版本、格式或 IO 错误交给界面显示。 */
    suspend fun load(): EncodingSettings = withContext(Dispatchers.IO) {
        val preset = format.decodeFromString(Preset.serializer(), file.readText())
        require(preset.version == 1) { "不支持预设版本 ${preset.version}" }
        preset.settings
    }

    @android.annotation.SuppressLint("NewApi") // 仅桌面 Windows JVM 测试会进入；Android 使用同目录 rename。
    private fun replaceOnWindows(source: File, target: File) {
        java.nio.file.Files.move(source.toPath(), target.toPath(),
            java.nio.file.StandardCopyOption.ATOMIC_MOVE, java.nio.file.StandardCopyOption.REPLACE_EXISTING)
    }
}
