package top.xvii.zheguang.encoding

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import top.xvii.zheguang.FFmpegLogger
import top.xvii.zheguang.file.UriResolver

/** 素材已失去读取能力。界面可保留设置并请求用户重新选择。 */
class SourceUnavailableException(message: String, cause: Throwable? = null) : IOException(message, cause)

/** 一次导入的来源与读取地址。originalUri 供界面追踪，readUri 供播放器和 MediaCodec 读取。 */
class ImportedSource internal constructor(val originalUri: Uri, val displayName: String, val file: File, internal val staged: File?) {
    /** 持久授权的内容 URI，或仅供本进程使用的私有暂存文件 URI。 */
    val readUri: Uri get() = staged?.let(Uri::fromFile) ?: originalUri
}

/** 导入系统选择或分享的 content URI，保留可跨 Activity 生命周期读取的地址。所有文件访问均切换到 IO。 */
class SourceAccess(context: Context) {
    private val app = context.applicationContext
    private val resolver = app.contentResolver
    private val paths = UriResolver(app)

    /** 根据 Intent 返回的 [grantFlags] 尝试持久化只读授权；临时授权在调用期间复制到唯一文件。 */
    suspend fun prepare(uri: Uri, grantFlags: Int): ImportedSource {
        require(uri.scheme == ContentResolver.SCHEME_CONTENT && !uri.authority.isNullOrBlank()) { "请从系统文件选择器选择视频" }
        var created: File? = null
        var delivered = false
        try {
            val source = withContext(Dispatchers.IO) {
                val owner = app.packageManager.resolveContentProvider(requireNotNull(uri.authority), 0)
                require(owner?.applicationInfo?.uid != app.applicationInfo.uid) { "请从系统文件选择器选择素材" }
                val name = paths.getFileNameFromUri(uri) ?: "视频"
                val persistent = persistIfAvailable(uri, grantFlags)
                val direct = if (persistent && uri.authority == "com.android.externalstorage.documents") {
                    paths.getFilePathFromUri(uri)?.let(::File)?.takeIf { it.isAbsolute && it.isFile }
                } else null
                val file = open(uri).use { stream ->
                    direct ?: copyImport(File(app.noBackupFilesDir, "encoding-imports"), stream).also { created = it }
                }
                ImportedSource(uri, name, file, created)
            }
            delivered = true
            return source
        } finally {
            if (!delivered) withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) { created?.let(::removeStaged) }
        }
    }

    /** 每次探测或编码前验证输入并返回可寻址文件。失效时抛出 [SourceUnavailableException] 供界面重选。 */
    suspend fun fileForRead(source: ImportedSource): File = withContext(Dispatchers.IO) {
        if (source.staged == null) open(source.originalUri).use { /* 源 URI 仍可读取。 */ }
        if (!source.file.isFile || !source.file.canRead()) throw SourceUnavailableException("无法读取源片，请重新选片")
        source.file
    }

    /** 清理本次临时导入创建的文件。保留原始媒体和其他导入的输入，可重复调用。 */
    suspend fun discard(source: ImportedSource): Unit = withContext(Dispatchers.IO) {
        source.staged?.let(::removeStaged)
        Unit
    }

    private fun persistIfAvailable(uri: Uri, flags: Int): Boolean {
        if (resolver.persistedUriPermissions.any { it.uri == uri && it.isReadPermission }) return true
        val required = Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION
        if (flags and required != required) return false
        return try {
            resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            true
        } catch (error: SecurityException) {
            FFmpegLogger.e("提供方拒绝持久授权，转为暂存当前素材", error)
            false
        }
    }

    private fun open(uri: Uri): InputStream = try {
        resolver.openInputStream(uri) ?: throw SourceUnavailableException("无法打开所选视频，请重新选片")
    } catch (error: SecurityException) {
        FFmpegLogger.e("素材读取授权已失效", error)
        throw SourceUnavailableException("视频读取权限已失效，请重新选片", error)
    } catch (error: FileNotFoundException) {
        FFmpegLogger.e("无法打开源素材", error)
        throw SourceUnavailableException("无法打开所选视频，请重新选片", error)
    }
}

internal suspend fun copyImport(directory: File, stream: InputStream): File {
    if (!directory.isDirectory && !directory.mkdirs() && !directory.isDirectory) throw IOException("无法创建素材暂存目录")
    val target = File.createTempFile("source-", ".media", directory)
    var complete = false
    try {
        val job = currentCoroutineContext()
        target.outputStream().buffered().use { output ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                job.ensureActive()
                val count = stream.read(buffer)
                if (count < 0) break
                output.write(buffer, 0, count)
            }
        }
        if (target.length() == 0L) throw SourceUnavailableException("所选文件为空，请重新选片")
        complete = true
        return target
    } finally {
        if (!complete) removeStaged(target)
    }
}

private fun removeStaged(file: File) {
    if (!file.delete() && file.exists()) throw IOException("素材暂存文件清理失败")
}
