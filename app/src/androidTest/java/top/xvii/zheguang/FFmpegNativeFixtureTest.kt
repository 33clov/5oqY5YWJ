package top.xvii.zheguang

import android.system.Os
import android.system.OsConstants
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.FFprobeKit
import com.arthenica.ffmpegkit.ReturnCode
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 在关闭兼容模式的 16 KB 设备中验证 FFmpeg 原生转码、探测和完整解码。
 * 仅在显式传 native16kbFixtures=true 时执行，普通仪器化运行跳过此专项用例。
 * 专项执行从测试进程读取预先导入的双视频素材；缺失素材直接失败，不替换为桩。
 * 测试运行于仪器化线程，阻塞文件与 FFmpeg 工作显式切到 IO 调度器。
 */
@RunWith(AndroidJUnit4::class)
class FFmpegNativeFixtureTest {
    /** 验证两段真实视频，写入唯一新产物与 JSON 报告；不覆盖或删除已有素材。 */
    @Test
    fun transcodeAndDecodeBothFixturesWithoutPageSizeCompatibility() {
        assumeTrue(
            "16 KB 双素材专项需显式传入 native16kbFixtures=true",
            InstrumentationRegistry.getArguments().getString("native16kbFixtures") == "true"
        )
        runBlocking(Dispatchers.IO) {
            assertEquals("必须使用真正的 16 KB 内核", 16384L, Os.sysconf(OsConstants._SC_PAGESIZE))
            val linkerMode = shellProperty("bionic.linker.16kb.app_compat.enabled")
            assertTrue("链接器兼容模式必须关闭", linkerMode == "fatal" || linkerMode == "false")
            assertEquals("包管理器兼容模式必须关闭", "true", shellProperty("pm.16kb.app_compat.disabled"))
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            val directory = File(context.filesDir, "codex-fixtures")
            assertTrue("输出目录必须可创建", directory.isDirectory || directory.mkdirs())
            val runId = System.currentTimeMillis()
            val results = JSONArray()
            val fixtures = listOf("video_20261016_233803.mp4", "video_20261016_233809.mp4")
            for ((index, fixture) in fixtures.withIndex()) {
                val input = File(directory, "input-$fixture")
                // 测试壳读取固定的已知素材，无需向被测应用授予媒体库权限。
                val descriptor = InstrumentationRegistry.getInstrumentation().uiAutomation
                    .executeShellCommand("cat /sdcard/Movies/CodexFixtures/$fixture")
                android.os.ParcelFileDescriptor.AutoCloseInputStream(descriptor).use { source ->
                    input.outputStream().use { target -> source.copyTo(target) }
                }
                assertTrue("真实素材缺失或不可读：$fixture", input.isFile && input.canRead() && input.length() > 0)
                val output = File(directory, "native-16kb-$runId-${index + 1}.mp4")
                assertTrue("必须创建新产物，不能复用旧文件", !output.exists())
                val arguments = arrayOf(
                    "-i", input.absolutePath, "-t", "2", "-vf", "scale=320:-2",
                    "-c:v", "libx264", "-preset", "ultrafast", "-c:a", "aac", output.absolutePath
                )
                val encode = FFmpegKit.executeWithArguments(arguments)
                assertTrue("设备转码失败：${encode.output}", ReturnCode.isSuccess(encode.returnCode))
                assertTrue("转码必须生成非空新文件", output.isFile && output.length() > 0)
                val probe = FFprobeKit.executeWithArguments(arrayOf(
                    "-v", "error", "-show_streams", "-show_format", "-of", "json", output.absolutePath
                ))
                assertTrue("设备探测失败：${probe.output}", ReturnCode.isSuccess(probe.returnCode))
                val metadata = JSONObject(probe.output ?: error("FFprobe 没有输出"))
                val streams = metadata.getJSONArray("streams")
                val video = (0 until streams.length()).map(streams::getJSONObject)
                    .first { it.getString("codec_type") == "video" }
                val audio = (0 until streams.length()).map(streams::getJSONObject)
                    .first { it.getString("codec_type") == "audio" }
                assertEquals("h264", video.getString("codec_name"))
                assertEquals(320, video.getInt("width"))
                assertEquals(568, video.getInt("height"))
                assertEquals("aac", audio.getString("codec_name"))
                val duration = metadata.getJSONObject("format").getString("duration").toDouble()
                assertTrue("时长必须接近 2 秒", duration in 1.95..2.15)
                val decode = FFmpegKit.executeWithArguments(arrayOf(
                    "-v", "error", "-i", output.absolutePath,
                    "-map", "0:v:0", "-map", "0:a:0", "-f", "null", "-"
                ))
                assertTrue("设备完整解码失败：${decode.output}", ReturnCode.isSuccess(decode.returnCode))
                assertTrue("设备完整解码不应输出错误", decode.output.orEmpty().isBlank())
                val result = JSONObject()
                    .put("input", fixture).put("output", output.name).put("bytes", output.length())
                    .put("modifiedAt", output.lastModified()).put("arguments", JSONArray(arguments.toList()))
                    .put("nativeEncodeExit", encode.returnCode?.value)
                    .put("nativeProbeExit", probe.returnCode?.value)
                    .put("nativeDecodeExit", decode.returnCode?.value).put("probe", metadata)
                results.put(result)
                println("FFMPEG_16KB_OUTPUT: ${output.absolutePath}")
            }
            File(directory, "native-16kb-verification.json").writeText(JSONObject()
                .put("status", "PASS").put("runId", runId).put("pageSize", 16384)
                .put("linkerCompatibility", linkerMode).put("results", results).toString(2))
        }
    }

    private fun shellProperty(name: String): String {
        val descriptor = InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand("getprop $name")
        return android.os.ParcelFileDescriptor.AutoCloseInputStream(descriptor).bufferedReader().use { it.readText().trim() }
    }
}
