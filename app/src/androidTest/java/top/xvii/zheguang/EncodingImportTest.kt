package top.xvii.zheguang

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import androidx.test.core.app.ActivityScenario
import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.ReturnCode
import top.xvii.zheguang.ui.MainActivity
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import top.xvii.zheguang.encoding.*
import java.io.File

@RunWith(AndroidJUnit4::class)
class EncodingImportTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun sendMultipleUsesOrderAndDeduplicatesClipData() {
        val first = Uri.parse("content://media/external/video/media/101")
        val second = Uri.parse("content://media/external/video/media/102")
        val share = Intent(Intent.ACTION_SEND_MULTIPLE).setType("video/*")
            .putParcelableArrayListExtra(Intent.EXTRA_STREAM, arrayListOf(first, second))
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        share.clipData = ClipData.newRawUri("video", first)
        assertEquals(listOf(first, second), sharedVideos(share).map { it.uri })
    }

    @Test fun nonUriOrNonContentStreamIsIgnored() {
        val share = Intent(Intent.ACTION_SEND).setType("video/mp4").putExtra(Intent.EXTRA_STREAM, Intent())
        assertTrue(sharedVideos(share).isEmpty())
        share.putExtra(Intent.EXTRA_STREAM, Uri.parse("file:///missing.mp4"))
        assertTrue(sharedVideos(share).isEmpty())
    }

    @Test fun systemResolvesBothVideoShareActionsToTheEncodingActivity() {
        for (action in listOf(Intent.ACTION_SEND, Intent.ACTION_SEND_MULTIPLE)) {
            val send = Intent(action).setType("video/mp4").setPackage(context.packageName)
            val resolved = context.packageManager.resolveActivity(send, android.content.pm.PackageManager.MATCH_DEFAULT_ONLY)
            assertEquals(top.xvii.zheguang.ui.MainActivity::class.java.name, resolved?.activityInfo?.name)
        }
    }

    @Test fun pickerRequestsOnlyOpenableVideoDocuments() {
        val intent = PickEncodingVideos().createIntent(context, Unit)
        assertEquals(Intent.ACTION_OPEN_DOCUMENT, intent.action)
        assertEquals("video/*", intent.type)
        assertTrue(intent.hasCategory(Intent.CATEGORY_OPENABLE))
        assertTrue(intent.getBooleanExtra(Intent.EXTRA_ALLOW_MULTIPLE, false))
    }

    @Test fun pickerCarriesReturnedUrisAndGrantFlags() {
        val one = Uri.parse("content://documents/video/13")
        val two = Uri.parse("content://documents/video/15")
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
        val data = Intent().setData(one).addFlags(flags)
        data.clipData = ClipData.newRawUri("video", one).apply { addItem(ClipData.Item(two)) }
        val picker = PickEncodingVideos()
        assertEquals(listOf(InputGrant(one, flags), InputGrant(two, flags)), picker.parseResult(android.app.Activity.RESULT_OK, data))
        assertTrue(picker.parseResult(android.app.Activity.RESULT_CANCELED, data).isEmpty())
    }

    @Test fun consecutiveOutputReportsRemainIndependent() = runBlocking(Dispatchers.IO) {
        val input = makeWorkflowFixture(context)
        try {
            val manager = top.xvii.zheguang.ffmpeg.FFmpegManager(context)
            repeat(24) {
                val source = manager.probeSource(input.path)
                assertEquals(320, source.displayWidth)
                assertEquals(1, source.audioTracks.size)
            }
        } finally {
            input.delete()
        }
    }

    @Test fun rotatedVideoSharedToHomeRetainsDisplayDimensionsAndTracks() {
        assumeTrue(Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
        val fixture = makeWorkflowFixture(context)
        val rotated = File.createTempFile("workflow-portrait-", ".mp4", context.cacheDir)
        var published: Uri? = null
        try {
            val remux = FFmpegKit.executeWithArguments(arrayOf("-y", "-i", fixture.path, "-map", "0",
                "-c", "copy", "-metadata:s:v:0", "rotate=90", rotated.path))
            assertTrue(remux.output, ReturnCode.isSuccess(remux.returnCode))
            val uri = ExportDestination(context).publish(rotated, null, "encoding-portrait-test", PublicationGuard())
            published = uri
            val share = Intent(context, MainActivity::class.java).setAction(Intent.ACTION_SEND).setType("video/mp4")
                .putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            ActivityScenario.launch<MainActivity>(share).use { scenario ->
                var source: top.xvii.zheguang.ui.encoding.StudioSource? = null
                val deadline = SystemClock.elapsedRealtime() + 60_000
                while (source == null && SystemClock.elapsedRealtime() < deadline) {
                    scenario.onActivity { source = it.encodingModel.state.value.source }
                    if (source == null) SystemClock.sleep(100)
                }
                val info = requireNotNull(source?.info) { source?.error ?: "未能读取分享的视频" }
                assertEquals(uri, source?.original)
                assertEquals(90, info.rotation)
                assertEquals(180, info.displayWidth)
                assertEquals(320, info.displayHeight)
                assertEquals(listOf(1), info.audioTracks.map { it.index })
            }
        } finally {
            published?.let { context.contentResolver.delete(it, null, null) }
            fixture.delete()
            rotated.delete()
        }
    }

    @Test fun unreadableShareRetainsUriAndOffersReselection() = runBlocking(Dispatchers.IO) {
        val runtime = top.xvii.zheguang.ui.encoding.EncodingRuntime(context)
        try {
            val uri = Uri.parse("content://encoding-test-missing-provider/expired")
            val source = runtime.read(InputGrant(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION))
            assertEquals(uri, source.original)
            assertNull(source.info)
            assertTrue(source.error.orEmpty().contains("重新选片"))
        } finally { runtime.close() }
    }

    @Test fun ephemeralSourceReadsFromPrivateCopyAfterOriginalIsRemoved() {
        assumeTrue(Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
        runBlocking(Dispatchers.IO) {
            val source = makeWorkflowFixture(context)
            var uri: Uri? = null
            val runtime = top.xvii.zheguang.ui.encoding.EncodingRuntime(context)
            try {
                val published = ExportDestination(context).publish(source, null, "encoding-import-test", PublicationGuard())
                uri = published
                val share = Intent(Intent.ACTION_SEND).setType("video/mp4")
                    .putExtra(Intent.EXTRA_STREAM, published).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                val input = runtime.read(sharedVideos(share).single())
                assertEquals(published, input.original)
                val imported = requireNotNull(input.imported)
                assertNotNull(input.info)
                assertEquals(1, context.contentResolver.delete(published, null, null))
                uri = null
                assertArrayEquals(source.readBytes(), imported.file.readBytes())
            } finally {
                uri?.let { context.contentResolver.delete(it, null, null) }
                runtime.close()
                source.delete()
            }
        }
    }
}

/** 在仪器化 IO 线程生成已知的 H.264 和 AAC 交错素材，返回测试专用文件。 */
internal fun makeWorkflowFixture(context: Context): File {
    val fixture = File.createTempFile("workflow-source-", ".mp4", context.cacheDir)
    val encoded = com.arthenica.ffmpegkit.FFmpegKit.executeWithArguments(arrayOf(
        "-y", "-f", "lavfi", "-i", "testsrc2=size=320x180:rate=24",
        "-f", "lavfi", "-i", "sine=frequency=440:sample_rate=48000",
        "-t", "4", "-c:v", "libx264", "-preset", "ultrafast", "-pix_fmt", "yuv420p",
        "-c:a", "aac", fixture.path
    ))
    assertTrue(encoded.output, com.arthenica.ffmpegkit.ReturnCode.isSuccess(encoded.returnCode))
    return fixture
}
