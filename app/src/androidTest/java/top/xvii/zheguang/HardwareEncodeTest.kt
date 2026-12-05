package top.xvii.zheguang

import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR
import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import top.xvii.zheguang.encoding.*
import top.xvii.zheguang.encoding.hardware.*

@RunWith(AndroidJUnit4::class)
class HardwareEncodeTest {
    @Test fun avc() = checkCodec("video/avc", "h264")
    @Test fun hevc() = checkCodec("video/hevc", "hevc")

    /** 虚拟设备的系统软件组件同样可验证 EGL、EOS、裁取与封装，独立于硬件身份验收。 */
    @Test fun platformSoftwareCodecExercisesSurfacePipeline() = checkCodec("video/avc", "h264", platformSoftware = true)

    @Test fun rotatedVariableRateUsesSourceTimestampsAndDisplayOrientation() = runBlocking(Dispatchers.IO) {
        val f = EncodingDeviceFixture()
        val base = File(f.directory, "vfr.mp4")
        val rotated = File(f.directory, "rotated.mp4")
        f.run(listOf("ffmpeg", "-f", "lavfi", "-i", "testsrc2=s=160x96:r=12:d=1",
            "-vf", "select='not(eq(mod(n,3),1))'", "-fps_mode", "vfr", "-c:v", "libx264", "-bf", "0", base.path))
        f.run(listOf("ffmpeg", "-i", base.path, "-c", "copy", "-metadata:s:v:0", "rotate=90", rotated.path))
        val component = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.firstOrNull {
            it.isEncoder && "video/avc" in it.supportedTypes &&
                MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface in it.getCapabilitiesForType("video/avc").colorFormats
        }
        assumeTrue("系统没有 AVC Surface 编码器", component != null)
        val plan = ResolvedEncoding(requireNotNull(component).name, "video/avc", 0, 96, 160,
            ResolvedColor("yuv420p", 8), EncoderRate(bitrate = 1_000_000),
            hardware = HardwareFormat(BITRATE_MODE_VBR, 12.0, 1f))
        val result = HardwareEncoder(f.manager).encode(BackendRequest(plan, rotated, File(f.directory, "vfr-out.mp4"), f.directory))
        suspend fun timestamps(file: File): List<Double> {
            val csv = f.run(listOf("ffprobe", "-v", "error", "-select_streams", "v:0", "-show_entries",
                "frame=best_effort_timestamp_time", "-of", "csv=p=0", file.path))
            return csv.lines().mapNotNull { it.substringBefore(',').trim().toDoubleOrNull() }
        }
        val input = timestamps(rotated)
        val encoded = timestamps(result.file)
        assertTrue(input.zipWithNext { a, b -> ((b - a) * 100).toInt() }.distinct().size > 1)
        assertEquals(input.size, encoded.size)
        input.zip(encoded).forEach { (a, b) -> assertEquals(a, b, 0.002) }
        suspend fun gray(file: File): ByteArray {
            val frame = File(f.directory, file.name + ".gray")
            f.run(listOf("ffmpeg", "-i", file.path, "-frames:v", "1", "-vf", "scale=24:40,format=gray",
                "-f", "rawvideo", frame.path))
            return frame.readBytes()
        }
        val before = gray(rotated)
        val after = gray(result.file)
        assertEquals(before.size, after.size)
        val error = before.indices.map { kotlin.math.abs((before[it].toInt() and 255) - (after[it].toInt() and 255)) }.average()
        assertTrue("旋转画面的缩略图平均亮度差为 $error", error < 18)
    }

    private fun checkCodec(mime: String, expected: String, platformSoftware: Boolean = false) = runBlocking(Dispatchers.IO) {
        val fixture = EncodingDeviceFixture()
        val catalog = hardwareCapabilities()
        val base = ResolvedEncoding("", mime, 0, 160, 96, ResolvedColor("yuv420p", 8),
            EncoderRate(bitrate = 500_000), listOf(OutputTrack(1, TrackAction.CopyAudio)),
            PictureOptions(frameRate = "30000/1001"), hardware = HardwareFormat(BITRATE_MODE_VBR, 30000.0/1001, 1f))
        val cap = catalog.firstOrNull { it.mime == mime && it.kind == EncoderKind.Hardware &&
            it.hardware?.validate?.invoke(base.copy(encoderName = it.name)) == true }
        val component = if (platformSoftware && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.firstOrNull {
                it.isEncoder && it.isSoftwareOnly && mime in it.supportedTypes &&
                    MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface in it.getCapabilitiesForType(mime).colorFormats
            }?.name
        } else cap?.name
        assumeTrue("设备未报告所需 $mime 组件；目录=${catalog.map { it.name }}", component != null)
        val name = requireNotNull(component)
        fixture.sample()
        val request = BackendRequest(base.copy(encoderName = name), fixture.source, File(fixture.directory, "out.mp4"),
            fixture.directory, EncodeInterval(500_000, 1_500_000))
        val result = HardwareEncoder(fixture.manager).encode(request)
        assertEquals(name, result.encoderName)
        fixture.verify(result.file, expected, 1.0, result.encoderName)
    }
}
