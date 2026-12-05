package top.xvii.zheguang

import android.content.ContentValues
import android.content.Intent
import android.os.Build
import android.provider.MediaStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.ReturnCode
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import top.xvii.zheguang.encoding.SourceAccess
import top.xvii.zheguang.encoding.SourceUnavailableException
import top.xvii.zheguang.ffmpeg.FFmpegManager

/** 在真实 ContentResolver 和随包 FFprobe 上验证临时授权导入、源轨探测和素材清理。 */
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = Build.VERSION_CODES.Q)
class EncodingSourceAccessInstrumentedTest {
    @Test fun temporaryMediaStoreSourceSurvivesProviderRemoval() = runBlocking(Dispatchers.IO) {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val resolver = app.contentResolver
        val fixture = File.createTempFile("source-probe-", ".mp4", app.cacheDir)
        try {
            val generated = FFmpegKit.executeWithArguments(arrayOf("-y", "-v", "error", "-f", "lavfi",
                "-i", "color=c=black:size=160x90:rate=30000/1001", "-f", "lavfi", "-i", "anullsrc",
                "-t", "1", "-c:v", "mpeg4", "-c:a", "aac", fixture.absolutePath))
            assertTrue(generated.output, ReturnCode.isSuccess(generated.returnCode))
            val values = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, fixture.name)
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }
            val uri = requireNotNull(resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values))
            var pendingUri: android.net.Uri? = uri
            try {
                requireNotNull(resolver.openOutputStream(uri)).use { out ->
                    fixture.inputStream().use { it.copyTo(out) }
                }
                val access = SourceAccess(app)
                val source = access.prepare(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                try {
                    assertEquals(uri, source.originalUri)
                    assertEquals("file", source.readUri.scheme)
                    assertEquals(1, resolver.delete(uri, null, null))
                    pendingUri = null
                    val input = access.fileForRead(source).absolutePath
                    val info = FFmpegManager(app).probeSource(input)
                    assertEquals(160, info.displayWidth)
                    assertEquals(90, info.displayHeight)
                    assertEquals("30000/1001", info.averageFrameRate)
                    assertEquals("aac", info.audioTracks.single().codec)
                    assertTrue((info.durationMs ?: 0) in 950L..1100L)
                    assertThrows(SourceUnavailableException::class.java) {
                        runBlocking { access.prepare(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
                    }
                    println("编码素材探测 ${Build.MODEL} API ${Build.VERSION.SDK_INT} MPEG-4/AAC ${info.displayWidth}x${info.displayHeight} ${info.averageFrameRate} ${info.durationMs}ms")
                } finally {
                    access.discard(source)
                }
                assertFalse(File(requireNotNull(source.readUri.path)).exists())
            } finally {
                pendingUri?.let { resolver.delete(it, null, null) }
            }
        } finally {
            assertTrue(fixture.delete())
        }
    }
}
