package top.xvii.zheguang.encoding

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import java.io.IOException
import java.io.InputStream
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.mockito.Mockito.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SourceAccessTest {
    @get:Rule val directory = TemporaryFolder()

    @Test fun grantFlagsControlPersistenceAndEachImportHasItsOwnFile() = runBlocking {
        val app = mock(Context::class.java)
        val resolver = mock(ContentResolver::class.java)
        val uri = mock(Uri::class.java)
        val packageManager = mock(PackageManager::class.java)
        val applicationInfo = mock(android.content.pm.ApplicationInfo::class.java)
        `when`(app.applicationContext).thenReturn(app)
        `when`(app.contentResolver).thenReturn(resolver)
        `when`(app.packageManager).thenReturn(packageManager)
        `when`(app.applicationInfo).thenReturn(applicationInfo)
        `when`(app.noBackupFilesDir).thenReturn(directory.root)
        `when`(uri.scheme).thenReturn("content")
        `when`(uri.authority).thenReturn("video.provider")
        `when`(resolver.persistedUriPermissions).thenReturn(emptyList())
        `when`(resolver.openInputStream(uri)).thenAnswer { "video".byteInputStream() }
        val access = SourceAccess(app)
        val read = Intent.FLAG_GRANT_READ_URI_PERMISSION
        val first = access.prepare(uri, read)
        verify(resolver, never()).takePersistableUriPermission(uri, read)
        val second = access.prepare(uri, read or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        verify(resolver).takePersistableUriPermission(uri, read)
        assertEquals("video", access.fileForRead(first).readText())
        access.discard(first)
        access.discard(first)
        assertFalse(first.file.exists())
        assertEquals("video", access.fileForRead(second).readText())
        access.discard(second)
    }

    @Test fun repeatedImportsGetSeparateCompleteFiles() = runBlocking {
        val bytes = ByteArray(150_000) { (it % 31).toByte() }
        val first = copyImport(directory.root, bytes.inputStream())
        val second = copyImport(directory.root, bytes.inputStream())
        assertNotEquals(first, second)
        assertArrayEquals(bytes, first.readBytes())
        assertArrayEquals(bytes, second.readBytes())
    }

    @Test fun failedCopyRemovesOnlyItsOwnPartialFile() {
        val existing = directory.newFile("existing.media").apply { writeText("keep") }
        val stream = object : InputStream() {
            var sent = false
            override fun read(): Int {
                if (sent) throw IOException("provider disconnected")
                sent = true
                return 65
            }
        }
        assertThrows(IOException::class.java) { runBlocking { copyImport(directory.root, stream) } }
        assertEquals(listOf(existing), directory.root.listFiles()?.toList())
        assertEquals("keep", existing.readText())
    }
}
