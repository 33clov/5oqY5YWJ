package top.xvii.zheguang.encoding

import org.junit.Assert.*
import org.junit.Test

class SoftwareEncoderTest {
    private val plan = ResolvedEncoding(
        encoderName = "libx265", mime = "video/hevc", videoStreamIndex = 3,
        width = 320, height = 180, color = ResolvedColor("yuv420p10le", 10),
        rate = EncoderRate(crf = 21.5, peak = 12_000_000, buffer = 24_000_000),
        tracks = listOf(OutputTrack(1, TrackAction.CopyAudio)),
        picture = PictureOptions(frameRate = "30000/1001")
    )

    @Test fun precisionMappingAndPathsSurviveArgumentGeneration() {
        val args = softwareArguments(plan, "source with spaces.mkv", "target with spaces.mp4")
        fun value(key: String) = args[args.indexOf(key) + 1]
        assertEquals("21.5", value("-crf"))
        assertEquals("12000000", value("-maxrate"))
        assertEquals("24000000", value("-bufsize"))
        assertEquals("30000/1001", value("-r"))
        assertEquals("0:3", value("-map"))
        assertTrue(args.contains("0:1"))
        assertEquals("source with spaces.mkv", value("-i"))
        assertEquals("target with spaces.mp4", args.last())
    }

    @Test fun sourceFrameTimingAppliesToBothPassesAndLeavesFixedRateIndependent() {
        val average = plan.copy(rate = EncoderRate(bitrate = 1_000_000, twoPass = true))
        val sourceTiming = average.copy(picture = PictureOptions())
        for (args in softwarePasses(sourceTiming, "clip", "out", "task", null)) {
            assertTrue(args.windowed(2).contains(listOf("-enc_time_base:v", "-1")))
            assertTrue(args.windowed(2).contains(listOf("-fps_mode", "passthrough")))
        }
        for (args in softwarePasses(average, "clip", "out", "task", null)) {
            assertFalse("-enc_time_base:v" in args)
            assertTrue(args.windowed(2).contains(listOf("-r", "30000/1001")))
        }
    }

    @Test fun twoPassEncodersShareOnlyTheirOwnStatsAndFirstPassDropsAudio() {
        val average = plan.copy(rate = EncoderRate(bitrate = 1_000_000, twoPass = true))
        for (name in listOf("libx264", "libx265")) {
            val passes = softwarePasses(average.copy(encoderName = name), "clip", "out", "/tmp/task one", null)
            assertEquals(2, passes.size)
            assertTrue("-an" in passes.first())
            assertFalse("out" in passes.first())
            assertEquals("out", passes.last().last())
            passes.forEachIndexed { i, args ->
                if (name == "libx264") {
                    assertEquals("${i + 1}", args[args.indexOf("-pass") + 1])
                    assertTrue(args[args.indexOf("-passlogfile") + 1].startsWith("/tmp/task one/"))
                } else {
                    val params = args[args.indexOf("-x265-params") + 1]
                    assertTrue(params.contains("pass=${i + 1}"))
                    assertTrue(params.contains("stats=/tmp/task one/"))
                }
            }
        }
    }
}
