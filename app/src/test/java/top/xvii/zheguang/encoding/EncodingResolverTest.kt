package top.xvii.zheguang.encoding

import org.junit.Assert.*
import org.junit.Test

class EncodingResolverTest {
    private val sdr = """{"format":{"duration":"100","format_name":"matroska"},"streams":[{"index":0,"codec_type":"video","codec_name":"h264","width":1920,"height":1080,"pix_fmt":"yuv420p","avg_frame_rate":"30000/1001","r_frame_rate":"30000/1001","color_space":"bt709","color_transfer":"bt709","color_primaries":"bt709","color_range":"tv"},{"index":1,"codec_type":"audio","codec_name":"aac","bit_rate":"128000"},{"index":5,"codec_type":"subtitle","codec_name":"subrip"}]}"""
    private val x265 = EncoderCapability("libx265", "video/hevc", EncoderKind.Software,
        setOf("yuv420p", "yuv420p10le"), setOf("zscale","tonemap"))
    private val hardware = EncoderCapability("vendor", "video/hevc", EncoderKind.Hardware, setOf("yuv420p"),
        hardware = ReportedHardware(10_000L..10_000_000L, setOf(0,1,2), 1..80, listOf(1 to 256), emptySet()) { true })
    private val settings = EncodingSettings(codec = VideoCodec.H265, subtitles = false)

    private fun resolveWith(s: EncodingSettings, source: String = sdr): Resolution =
        resolve(s, parseSource(source), listOf(hardware, x265))

    @Test fun automaticUsesHardwareUnlessPrecisionNeedsSoftwareAndManualReportsDepth() {
        assertEquals("vendor", (resolveWith(settings) as Resolution.Ready).plan.encoderName)
        val ten = settings.copy(color = ColorSettings(bitDepth = 10))
        assertEquals("libx265", (resolveWith(ten) as Resolution.Ready).plan.encoderName)
        val conflict = resolveWith(ten.copy(backend = BackendPreference.Hardware("vendor"))) as Resolution.Conflict
        assertEquals("bitDepth", conflict.field)
        assertTrue(conflict.suggestions.isNotEmpty())
    }

    @Test fun presetsTracksAndEncoderPrivateParametersAreResolvedOnce() {
        val a = AdvancedSettings(peakBitrate = 12_000_000, bufferBits = 24_000_000, preset = "slow", tune = "grain",
            profile = "main", level = "4.1", tier = "high", gop = 72, sceneCut = 37, bFrames = 3,
            referenceFrames = 4, aqMode = 2, aqStrength = 0.8, scaleAlgorithm = "lanczos")
        val s = settings.copy(advanced = a, goal = EncodingGoal.Quality(21.5), container = OutputContainer.MKV,
            subtitles = true, audioOverrides = mapOf(0 to AudioRule.Aac(96000, 48000, 1)))
        val p = (resolveWith(s) as Resolution.Ready).plan
        assertEquals("libx265", p.encoderName)
        val args = softwareArguments(p, "in", "out")
        fun value(key: String) = args[args.indexOf(key) + 1]
        val expected = mapOf("-crf" to "21.5", "-maxrate" to "12000000", "-bufsize" to "24000000",
            "-preset" to "slow", "-tune" to "grain", "-profile:v" to "main", "-g" to "72",
            "-bf" to "3", "-refs" to "4", "-b:a:0" to "96000", "-ar:a:0" to "48000", "-ac:a:0" to "1",
            "-c:s:0" to "copy", "-fps_mode" to "passthrough", "-f" to "matroska")
        expected.forEach { (key, expectedValue) -> assertEquals(key, expectedValue, value(key)) }
        assertTrue(value("-vf").contains("flags=lanczos"))
        val params = value("-x265-params").split(':')
        assertTrue(params.containsAll(listOf("level-idc=4.1","high-tier=1","scenecut=37","aq-mode=2","aq-strength=0.8")))
        assertTrue("0:5" in args && "-movflags" !in args)
    }

    @Test fun incompatibleSubtitleAndUnknownAudioBudgetReportFields() {
        assertEquals("subtitles", (resolveWith(settings.copy(subtitles = true)) as Resolution.Conflict).field)
        val size = settings.copy(goal = EncodingGoal.TargetSize(100_000_000), advanced = AdvancedSettings(twoPass = true))
        val result = (resolveWith(size) as Resolution.Ready).plan
        assertTrue(result.rate.twoPass)
        assertTrue(requireNotNull(result.videoBitrate) in 7_000_000..7_900_000)
        val missingAudio = resolveWith(size, sdr.replace("128000", "N/A")) as Resolution.Conflict
        assertEquals("audio", missingAudio.field)
        assertEquals("无法估算所保留音轨的大小", missingAudio.reason)
    }

    @Test fun hdrNeedsSourceTagsPrecisionAndAnExplicitDynamicDecision() {
        val hdr = sdr.replace("bt709", "bt2020").replace("bt2020\",\"color_transfer", "bt2020nc\",\"color_transfer")
            .replace("color_transfer\":\"bt2020", "color_transfer\":\"smpte2084").replace("yuv420p", "yuv420p10le")
        val map = settings.copy(color = ColorSettings(hdr = HdrMode.TO_SDR))
        val portable = x265.copy(filters = setOf("geq", "scale", "tonemap"))
        val mapped = resolve(map, parseSource(hdr), listOf(portable)) as Resolution.Ready
        assertTrue(mapped.plan.color.filters.any { it.startsWith("geq=") })
        assertTrue(resolve(map, parseSource(hdr), listOf(portable.copy(filters = setOf("scale", "tonemap"))))
            is Resolution.Conflict)
        val keep = settings.copy(color = ColorSettings(hdr = HdrMode.KEEP_HDR))
        val color = (resolveWith(keep, hdr) as Resolution.Ready).plan.color
        assertEquals(10, color.bitDepth)
        assertEquals("smpte2084", color.transfer)
        assertTrue(resolveWith(keep, sdr) is Resolution.Conflict)
        val dynamic = hdr.replace("\"width\":1920", "\"side_data_list\":[{\"side_data_type\":\"HDR Dynamic Metadata SMPTE2094-40 (HDR10+)\"}],\"width\":1920")
        assertTrue(resolveWith(keep, dynamic) is Resolution.Conflict)
        assertEquals("bt709", (resolveWith(settings.copy(color = ColorSettings(hdr = HdrMode.TO_SDR)), dynamic)
            as Resolution.Ready).plan.color.transfer)
    }
}
