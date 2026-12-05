package top.xvii.zheguang.file

import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import top.xvii.zheguang.FFmpegLogger
import java.io.File

/**
 * URI解析工具类，统一处理URI到文件路径的转换
 * 在 IO 线程核对可直接读取的路径，保留 URI 授权和 SAF 读取路径。
 */
class UriResolver(private val context: Context) {
    
    /**
     * 从URI获取文件路径（用于读取）
     * 在 IO 实际打开验证直接读取能力；失败返回原始 URI 字符串，实际执行前才注册 SAF。
     * provider 探测异常记录日志并保留 URI 授权，读取失败由执行链向 UI 表达。
     */
    fun getFilePathFromUri(uri: Uri): String? {
        // 探测失败不丢弃 content 授权；句柄只在实际执行前注册。
        val candidate = try {
            when {
                uri.scheme == "file" -> uri.path
                uri.scheme == "content" && uri.authority == "com.android.externalstorage.documents" &&
                    DocumentsContract.isDocumentUri(context, uri) -> {
                    val parts = DocumentsContract.getDocumentId(uri).split(":", limit = 2)
                    if (parts.size == 2 && parts[0].equals("primary", true)) {
                        val root = Environment.getExternalStorageDirectory().canonicalFile
                        val file = File(root, parts[1]).canonicalFile
                        file.path.takeIf { it.startsWith(root.path + File.separator) }
                    } else null
                }
                uri.scheme == "content" && Build.VERSION.SDK_INT < Build.VERSION_CODES.Q -> getDataColumn(uri)
                else -> null
            }
        } catch (error: Exception) {
            FFmpegLogger.e("直接路径探测失败，保留原始 URI：$uri", error)
            null
        }
        return candidate?.takeIf(::canReadDirectInput) ?: uri.toString()
    }

    /**
     * 从URI获取文件名
     */
    fun getFileNameFromUri(uri: Uri): String? {
        return try {
            val cursor = context.contentResolver.query(uri, null, null, null, null)
            cursor?.use {
                if (it.moveToFirst()) {
                    val displayNameIndex = it.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (displayNameIndex >= 0) {
                        it.getString(displayNameIndex)
                    } else {
                        uri.lastPathSegment
                    }
                } else {
                    uri.lastPathSegment
                }
            }
        } catch (e: Exception) {
            uri.lastPathSegment
        }
    }
    
    /**
     * 从MediaStore获取数据列
     */
    private fun getDataColumn(uri: Uri, selection: String? = null, selectionArgs: Array<String>? = null): String? {
        val column = MediaStore.Images.Media.DATA
        val projection = arrayOf(column)
        
        context.contentResolver.query(uri, projection, selection, selectionArgs, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val columnIndex = cursor.getColumnIndexOrThrow(column)
                return cursor.getString(columnIndex)
            }
        }
        
        return null
    }
}
