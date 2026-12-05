package top.xvii.zheguang.encoding

import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.util.UUID

/** 在 IO 线程将已探测的成片发布到媒体库或用户选择的文档树，返回可读结果 URI。 */
internal class ExportDestination(context: Context) {
    private val resolver = context.applicationContext.contentResolver

    fun publish(staged: File, folder: Uri?, title: String, guard: PublicationGuard): Uri {
        guard.checkActive()
        val extension = staged.extension.lowercase()
        require(extension in setOf("mp4", "mkv"))
        val mime = if (extension == "mp4") "video/mp4" else "video/x-matroska"
        val stem = title.substringBeforeLast('.', title).filter { it.isLetterOrDigit() || it in " _-" }
            .take(48).ifBlank { "视频" }
        val name = "$stem-${UUID.randomUUID()}.$extension"
        val length = staged.length()
        val destination = when {
            folder != null -> document(folder, name, mime)
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q -> mediaStore(name, mime)
            else -> throw IOException("请先选择输出文件夹")
        }
        return publishVerified(staged::inputStream, length, destination, guard)
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun mediaStore(name: String, mime: String): PendingPublication<Uri> {
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/折光")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values)
            ?: throw IOException("无法创建媒体库条目")
        return object : PendingPublication<Uri> {
            override fun open() = openOutput(uri)
            override fun commit(): Uri {
                val published = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
                if (resolver.update(uri, published, null, null) != 1) throw IOException("媒体库发布失败")
                return uri
            }
            override fun discard() {
                if (resolver.delete(uri, null, null) != 1) throw IOException("清理未发布媒体失败")
            }
        }
    }

    private fun document(tree: Uri, name: String, mime: String): PendingPublication<Uri> {
        val id = DocumentsContract.getTreeDocumentId(tree)
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, id)
        val columns = arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME)
        val existing: Set<String> = resolver.query(children, columns, null, null, null)?.use { cursor ->
            buildSet<String> {
                while (cursor.moveToNext()) {
                    if (cursor.getString(1) == name) throw IOException("输出文件名已存在")
                    add(cursor.getString(0))
                }
            }
        } ?: throw IOException("无法检查目标目录，请重选文件夹")
        val parent = DocumentsContract.buildDocumentUriUsingTree(tree, id)
        val uri = DocumentsContract.createDocument(resolver, parent, mime, name)
            ?: throw IOException("无法在所选文件夹创建文件")
        if (DocumentsContract.getDocumentId(uri) in existing) throw IOException("文件提供方返回了已有文件，无法保存此次导出")
        return object : PendingPublication<Uri> {
            override fun open() = openOutput(uri)
            override fun commit() = uri
            override fun discard() {
                if (!DocumentsContract.deleteDocument(resolver, uri)) throw IOException("清理未完成文档失败")
            }
        }
    }

    private fun openOutput(uri: Uri): OutputStream =
        resolver.openOutputStream(uri, "w") ?: throw IOException("打开输出文件失败")
}
