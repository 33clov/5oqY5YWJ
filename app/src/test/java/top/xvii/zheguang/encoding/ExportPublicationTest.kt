package top.xvii.zheguang.encoding

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.CancellationException
import org.junit.Assert.*
import org.junit.Test

class ExportPublicationTest {
    private val bytes = ByteArray(160_000) { it.toByte() }
    private class Destination(val failClose: Boolean = false) : PendingPublication<String> {
        var committed = false
        var discarded = false
        val stream = object : ByteArrayOutputStream() {
            override fun close() {
                if (failClose) throw IOException("close failed")
                super.close()
            }
        }
        override fun open() = stream
        override fun commit(): String { committed = true; return "new-uri" }
        override fun discard() { discarded = true }
    }

    @Test fun publishesAfterCopyAndClose() {
        val dest = Destination()
        val result = publishVerified({ bytes.inputStream() }, bytes.size.toLong(), dest, PublicationGuard())
        assertEquals("new-uri", result)
        assertArrayEquals(bytes, dest.stream.toByteArray())
        assertTrue(dest.committed)
        assertFalse(dest.discarded)
    }

    @Test fun closeFailureDiscardsDestination() {
        val dest = Destination(failClose = true)
        assertThrows(IOException::class.java) {
            publishVerified({ bytes.inputStream() }, bytes.size.toLong(), dest, PublicationGuard())
        }
        assertFalse(dest.committed)
        assertTrue(dest.discarded)
    }

    @Test fun inputCloseFailureNeverMakesTheDestinationVisible() {
        val dest = Destination()
        val input = object : java.io.ByteArrayInputStream(bytes) {
            override fun close() { throw IOException("source close failed") }
        }
        assertThrows(IOException::class.java) { publishVerified({ input }, bytes.size.toLong(), dest, PublicationGuard()) }
        assertFalse(dest.committed)
        assertTrue(dest.discarded)
    }

    @Test fun truncatedCopyCannotPublish() {
        val dest = Destination()
        assertThrows(IOException::class.java) {
            publishVerified({ bytes.inputStream() }, bytes.size + 1L, dest, PublicationGuard())
        }
        assertTrue(dest.discarded)
    }

    @Test fun repeatedCancelAndLatePublicationDoNotCommit() {
        val guard = PublicationGuard()
        val dest = Destination()
        assertTrue(guard.cancel())
        assertFalse(guard.cancel())
        assertThrows(CancellationException::class.java) {
            publishVerified({ bytes.inputStream() }, bytes.size.toLong(), dest, guard)
        }
        assertTrue(dest.discarded)
        assertFalse(dest.committed)
    }

    @Test fun cancelAfterCommitPreservesSuccess() {
        val dest = Destination()
        val guard = PublicationGuard()
        publishVerified({ bytes.inputStream() }, bytes.size.toLong(), dest, guard)
        assertFalse(guard.cancel())
        assertFalse(dest.discarded)
    }
}
