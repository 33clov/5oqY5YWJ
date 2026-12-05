package top.xvii.zheguang.encoding

import java.io.File
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** 指定 ENCODING_FFMPEG 时在主机实际生成素材、两遍编码并检查颜色和解码结果。 */
class NativeSoftwareSampleTest {
    @get:Rule val folder = TemporaryFolder()
    private val binary get() = System.getenv("ENCODING_FFMPEG")
    private val probe get() = File(requireNotNull(binary)).resolveSibling(
        if (File(requireNotNull(binary)).name.endsWith(".exe")) "ffprobe.exe" else "ffprobe").path

    private fun command(args: List<String>): String {
        val process = ProcessBuilder(args).directory(folder.root).redirectErrorStream(true).start()
        val log = process.inputStream.bufferedReader().use { it.readText() }
        assertEquals(log, 0, process.waitFor())
        return log
    }

    private fun runFfmpeg(args: List<String>) = command(listOf(requireNotNull(binary), "-v", "error") + args)
    private fun inspect(file: String) = command(listOf(probe, "-v", "error", "-show_streams", "-show_frames",
        "-read_intervals", "%+#5", "-of", "compact", file))

    private fun saveSamples(label: String) {
        val root = System.getenv("ENCODING_FIXTURE_OUTPUT") ?: return
        val destination = File(root, label + "-" + java.util.UUID.randomUUID())
        check(destination.mkdirs())
        folder.root.listFiles().orEmpty().filter { it.isFile }.forEach { it.copyTo(File(destination, it.name)) }
        println("编码验收素材 " + destination.absolutePath)
    }

    @Test fun twoPassWithFractionalTimestampsAndAudioCompletesForBothEncoders() {
        assumeTrue(!binary.isNullOrBlank())
        val input = "sample input.mkv"
        runFfmpeg(listOf("-f", "lavfi", "-i", "testsrc2=s=160x96:r=30000/1001:d=2", "-f", "lavfi",
            "-i", "sine=duration=2", "-c:v", "ffv1", "-c:a", "aac", input))
        for (name in listOf("libx264", "libx265")) {
            val plan = ResolvedEncoding(name, if (name == "libx264") "video/avc" else "video/hevc",
                0, 160, 96, ResolvedColor("yuv420p", 8), EncoderRate(bitrate = 200000, twoPass = true),
                listOf(OutputTrack(1, TrackAction.CopyAudio)), PictureOptions(frameRate = "30000/1001"))
            val output = "$name final.mp4"
            assertTrue(File(folder.root, name).mkdir())
            softwarePasses(plan, input, output, name, null).forEach { runFfmpeg(it.drop(1)) }
            val result = command(listOf(probe, "-v", "error", "-show_streams", "-of", "compact", output))
            assertTrue(result.contains("codec_name=aac"))
            assertTrue(result.contains("r_frame_rate=30000/1001"))
            assertTrue(result.contains(if (name == "libx264") "codec_name=h264" else "codec_name=hevc"))
            runFfmpeg(listOf("-xerror", "-i", output, "-f", "null", "-"))
        }
        val clipped = "preview.mp4"
        val preview = ResolvedEncoding("libx264", "video/avc", 0, 160, 96, ResolvedColor("yuv420p",8),
            EncoderRate(bitrate = 200000), listOf(OutputTrack(1, TrackAction.CopyAudio)))
        softwarePasses(preview, input, clipped, ".", EncodeInterval(500_000,1_500_000)).forEach {
            runFfmpeg(it.drop(1))
        }
        val duration = command(listOf(probe,"-v","error","-show_entries","format=duration","-of","csv=p=0",clipped))
        assertEquals(1.0, duration.trim().toDouble(), 0.08)
        saveSamples("two-pass")
    }

    @Test fun followSourceKeepsDistinctVariableFrameTimestampsForBothEncoders() {
        assumeTrue(!binary.isNullOrBlank())
        val input = "close-frames.mkv"
        runFfmpeg(listOf("-f", "lavfi", "-i", "testsrc2=s=160x96:r=20:d=0.3",
            "-vf", "settb=1/1000,setpts='if(eq(N,3),110,N*50)'",
            "-fps_mode", "passthrough", "-enc_time_base:v", "1:1000", "-c:v", "ffv1", input))
        fun timestamps(file: String): List<Long> = command(listOf(probe, "-v", "error", "-select_streams", "v:0",
            "-show_frames", "-show_entries", "frame=best_effort_timestamp", "-of", "csv=p=0", file))
            .lineSequence().mapNotNull { it.substringBefore(',').trim().toLongOrNull() }.toList()
        val sourcePts = timestamps(input)
        assertEquals(listOf(0L, 50L, 100L, 110L, 200L, 250L), sourcePts)
        for (encoder in listOf("libx264", "libx265")) {
            val mime = if (encoder == "libx264") "video/avc" else "video/hevc"
            val plan = ResolvedEncoding(encoder, mime, 0, 160, 96, ResolvedColor("yuv420p", 8),
                EncoderRate(crf = 22.0), mux = MuxOptions("matroska", false))
            val output = "$encoder-vfr.mkv"
            runFfmpeg(softwareArguments(plan, input, output).drop(1))
            assertEquals(encoder, sourcePts, timestamps(output))
        }
    }

    @Test fun pqAndHlgPreserveAndMapActualSamples() {
        assumeTrue(!binary.isNullOrBlank())
        for (trc in listOf("smpte2084", "arib-std-b67")) {
            // 三块 10-bit YCbCr 测片依次为暗部、暖肤色近似值及中性高光。
            val chart = "nullsrc=s=192x96:r=12:d=1,format=yuv444p10le," +
                "geq=lum='if(lt(X,64),128,if(lt(X,128),490,780))':" +
                "cb='if(between(X,64,127),466,512)':cr='if(between(X,64,127),586,512)'"
            val master = "G(13250,34500)B(7500,3000)R(34000,16000)WP(15635,16450)L(10000000,1)"
            val hdr = if (trc == "smpte2084") listOf("master-display=$master", "max-cll=1000,400") else emptyList()
            val color = ResolvedColor("yuv420p10le", 10, trc, "bt2020", "bt2020nc", "tv", hdrParams = hdr)
            val plan = ResolvedEncoding("libx265", "video/hevc", 0, 192, 96, color, EncoderRate(crf = 10.0))
            val source = "$trc source.mp4"
            val generate = softwareArguments(plan, chart, source).drop(1)
            runFfmpeg(listOf("-f", "lavfi") + generate)
            val keep = "$trc keep.mp4"
            runFfmpeg(softwareArguments(plan, source, keep).drop(1))
            for (clip in listOf(source, keep)) {
                val tags = inspect(clip)
                for (value in listOf("color_transfer=$trc", "pix_fmt=yuv420p10le", "color_primaries=bt2020",
                    "color_space=bt2020nc")) assertTrue(tags, tags.contains(value))
                if (hdr.isNotEmpty()) for (tag in listOf("Mastering display metadata", "max_content=1000",
                    "max_average=400", "max_luminance=10000000/10000")) assertTrue(tags, tags.contains(tag))
            }
            val sdr = "$trc sdr.mp4"
            runFfmpeg(softwareArguments(plan.copy(color = toneMappedColor()), source, sdr).drop(1))
            val tags = inspect(sdr)
            assertTrue(tags, tags.contains("color_transfer=bt709") && tags.contains("pix_fmt=yuv420p|"))
            assertFalse(tags, tags.contains("Mastering display metadata") || tags.contains("Content light level metadata"))
            val raw = "$trc.raw"
            runFfmpeg(listOf("-i", sdr, "-frames:v", "1", "-pix_fmt", "rgb24", "-f", "rawvideo", raw))
            val reference = "$trc reference.rgb"
            runFfmpeg(listOf("-i", source, "-vf", toneMappedColor().filters.joinToString(","),
                "-frames:v", "1", "-pix_fmt", "rgb24", "-f", "rawvideo", reference))
            val portable = "$trc portable.rgb"
            runFfmpeg(listOf("-i", source, "-vf", portableToneMap(trc, "tv").joinToString(","),
                "-frames:v", "1", "-pix_fmt", "rgb24", "-f", "rawvideo", portable))
            val portablePixels = File(folder.root, portable).readBytes()
            val ref = File(folder.root, reference).readBytes()
            val pixels = File(folder.root, raw).readBytes()
            for (x in listOf(32, 96, 160)) for (channel in 0..2) {
                val offset = (48 * 192 + x) * 3 + channel
                assertEquals("浮点转换 $trc x=$x 通道 $channel", (ref[offset].toInt() and 255).toDouble(),
                    (portablePixels[offset].toInt() and 255).toDouble(), 5.0)
                assertEquals("参考转换 $trc x=$x 通道 $channel", (ref[offset].toInt() and 255).toDouble(),
                    (pixels[offset].toInt() and 255).toDouble(), 5.0)
            }
            fun rgb(x: Int) = (0..2).map { pixels[(48 * 192 + x) * 3 + it].toInt() and 255 }
            val dark = rgb(32)
            val skin = rgb(96)
            val light = rgb(160)
            assertTrue("$dark $skin $light", dark.max() < skin.min() && light.min() > skin.max())
            assertTrue("$skin", skin[0] > skin[1] && skin[1] > skin[2])
            assertTrue("$light", light.min() > 140 && light.max() - light.min() < 6)
            println("$trc 输出 RGB 暗部=$dark 暖色=$skin 高光=$light")
        }
        saveSamples("hdr")
    }
}
