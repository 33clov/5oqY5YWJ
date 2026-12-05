package top.xvii.zheguang

import android.content.Context
import android.content.ContentResolver
import android.net.Uri
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.mockito.Mockito.*
import top.xvii.zheguang.file.UriResolver
import top.xvii.zheguang.file.canReadDirectInput

class UriReadAccessTest {
    @get:Rule val temporary = TemporaryFolder()
    private val context = mock(Context::class.java)
    private fun uri(scheme: String, path: String?, text: String): Uri {
        val uri = mock(Uri::class.java)
        `when`(uri.scheme).thenReturn(scheme)
        `when`(uri.path).thenReturn(path)
        `when`(uri.toString()).thenReturn(text)
        return uri
    }

    @Test fun readableFileUriUsesActualOpenedFile() {
        val file = temporary.newFile("中文 (50%)!.mp4")
        file.writeText("readable")
        assertTrue(canReadDirectInput(file.path))
        assertEquals(file.path, UriResolver(context).getFilePathFromUri(uri("file", file.path, "file://${file.path}")))
    }

    @Test fun missingFileAndDirectoryAreNotDirectReadableInputs() {
        val missing = temporary.root.resolve("missing.mp4")
        assertFalse(canReadDirectInput(missing.path))
        assertFalse(canReadDirectInput(temporary.root.path))
        val original = "file://${missing.path}"
        assertEquals(original, UriResolver(context).getFilePathFromUri(uri("file", missing.path, original)))
    }

    @Test fun providerQueryPermissionFailurePreservesContentGrantIdentity() {
        val resolver = mock(ContentResolver::class.java)
        `when`(context.contentResolver).thenReturn(resolver)
        val original = "content://provider/document/42"
        val selected = uri("content", null, original)
        `when`(resolver.query(eq(selected), any(), isNull(), isNull(), isNull())).thenThrow(SecurityException("denied"))
        assertEquals(original, UriResolver(context).getFilePathFromUri(selected))
    }
}
