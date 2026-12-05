package top.xvii.zheguang

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import top.xvii.zheguang.encoding.*

@RunWith(AndroidJUnit4::class)
class HdrExportTest {
    @Test fun preservePq() = sample("smpte2084", true)
    @Test fun preserveHlg() = sample("arib-std-b67", true)
    @Test fun mapPq() = sample("smpte2084", false)
    @Test fun mapHlg() = sample("arib-std-b67", false)

    private fun sample(trc: String, preserve: Boolean) = runBlocking(Dispatchers.IO) {
        val f = EncodingDeviceFixture()
        val source = File(f.directory, "$trc.mp4")
        InstrumentationRegistry.getInstrumentation().context.assets.open("encoding/$trc.mp4").use { input ->
            source.outputStream().use { input.copyTo(it) }
        }
        val name = if (preserve) "libx265" else "libx264"
        val cap = softwareCapabilities(f.manager).first { it.name == name }
        android.util.Log.i("EncodingFixture", "$name pixels=${cap.pixels} zscale=${"zscale" in cap.filters}")
        if (preserve) assumeTrue("本机 x265 未报告 10-bit 输入", "yuv420p10le" in cap.pixels)
        else assumeTrue("包内缺少色调映射滤镜", "tonemap" in cap.filters && ("zscale" in cap.filters || "geq" in cap.filters))
        val info = f.manager.probeSource(source.path)
        assertEquals(trc, info.transfer)
        assertEquals(10, info.bitDepth)
        val settings = EncodingSettings(codec = if (preserve) VideoCodec.H265 else VideoCodec.H264,
            goal = EncodingGoal.Quality(crf = 10.0), backend = BackendPreference.Software(name),
            color = ColorSettings(hdr = if (preserve) HdrMode.KEEP_HDR else HdrMode.TO_SDR))
        val resolution = resolve(settings, info, listOf(cap))
        assertTrue(resolution.toString(), resolution is Resolution.Ready)
        val plan = (resolution as Resolution.Ready).plan
        val color = plan.color
        if (preserve && trc == "smpte2084") {
            assertTrue("应传递源 HDR10 静态元数据", color.hdrParams.contains("max-cll=1000,400"))
            assertTrue(color.hdrParams.any { it.startsWith("master-display=G(13250,34500)") })
        }
        val result = SoftwareEncoder(f.manager).encode(BackendRequest(plan, source, File(f.directory, "out.mp4"), f.directory))
        val tags = f.inspect(result.file).getJSONArray("streams").getJSONObject(0)
        assertEquals(color.transfer, tags.getString("color_transfer"))
        assertEquals(color.pixelFormat, tags.getString("pix_fmt"))
        assertEquals(color.matrix, tags.getString("color_space"))
        android.util.Log.i("EncodingFixture", "HDR source=$trc keep=$preserve encoder=$name stream=$tags")
        if (!preserve) checkPatches(f, result.file, trc)
    }

    private suspend fun checkPatches(f: EncodingDeviceFixture, file: File, trc: String) {
        val raw = File(f.directory, "sdr.rgb")
        f.run(listOf("ffmpeg", "-i", file.path, "-frames:v", "1", "-pix_fmt", "rgb24", "-f", "rawvideo", raw.path))
        val bytes = raw.readBytes()
        val reference = if (trc == "smpte2084") listOf(16,16,16,248,203,202,255,255,255)
            else listOf(27,27,27,221,126,114,253,253,253)
        val actual = listOf(32, 96, 160).flatMap { x -> (0..2).map { c -> bytes[(48 * 192 + x) * 3 + c].toInt() and 255 } }
        actual.zip(reference).forEach { (sample, ref) -> assertEquals("色块 $trc $actual", ref.toDouble(), sample.toDouble(), 12.0) }
    }
}
