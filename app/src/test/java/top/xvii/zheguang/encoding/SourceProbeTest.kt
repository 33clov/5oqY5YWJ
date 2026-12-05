package top.xvii.zheguang.encoding

import org.junit.Assert.*
import org.junit.Test

class SourceProbeTest {
    @Test fun trackBudgetUsesCurrentSourceIndicesAndPerTrackRules() {
        val source = SourceInfo(videoIndex = 0, durationMs = 1000, tracks = listOf(
            SourceTrack(2, "audio", bitrate = 8_000), SourceTrack(4, "audio"),
            SourceTrack(5, "subtitle", sizeBytes = 10), SourceTrack(8, "subtitle")))
        val unknown = estimateTrackBudget(EncodingSettings(), source, 500)
        assertNull(unknown.nonVideoBytes)
        assertEquals(listOf(4), unknown.unknownAudio)
        assertEquals(listOf(8), unknown.unknownSubtitles)
        val settings = EncodingSettings(audioOverrides = mapOf(1 to AudioRule.Aac(16_000)),
            subtitleOverrides = mapOf(1 to false))
        assertEquals(3510L, estimateTrackBudget(settings, source, 500).nonVideoBytes)
    }

    @Test fun rotationAndMissingFieldsRemainDistinct() {
        val info = parseSource("""{"streams":[{"index":0,"codec_type":"video","width":1920,"height":1080,"side_data_list":[{"rotation":90}]}]}""")
        assertEquals(1080, info.displayWidth)
        assertEquals(1920, info.displayHeight)
        assertEquals(90, info.rotation)
        assertNull(info.bitDepth)
        assertNull(info.durationMs)
        assertNull(info.transfer)
    }

    @Test fun tracksRetainGlobalIndicesAndTimestampsAndFrameSideData() {
        val info = parseSource("""{
          "format":{"format_name":"mov,mp4","duration":"100.501","size":"10000000"},
          "streams":[
            {"index":0,"codec_type":"video","disposition":{"attached_pic":1}},
            {"index":2,"codec_type":"audio","codec_name":"aac","bit_rate":"96000","tags":{"language":"eng"}},
            {"index":4,"codec_type":"video","pix_fmt":"yuv420p10le","color_transfer":"smpte2084","avg_frame_rate":"30000/1001","time_base":"1/90000","start_pts":-15},
            {"index":6,"codec_type":"subtitle","codec_name":"ass"},
            {"index":9,"codec_type":"audio","codec_name":"ac3","channels":6}
          ],
          "frames":[{"stream_index":4,"side_data_list":[{"side_data_type":"Mastering display metadata","max_luminance":"10000000/10000"}]}]
        }""")
        assertEquals(4, info.videoIndex)
        assertEquals(100501L, info.durationMs)
        assertEquals("30000/1001", info.averageFrameRate)
        assertNull(info.variableFrameRate)
        assertEquals("1/90000", info.timeBase)
        assertEquals(-15L, info.startPts)
        assertEquals(10, info.bitDepth)
        assertEquals("smpte2084", info.transfer)
        assertEquals(listOf(2, 9), info.audioTracks.map { it.index })
        assertEquals(96000L, info.audioTracks.first().bitrate)
        assertEquals("eng", info.audioTracks.first().language)
        assertEquals(6, info.subtitleTracks.single().index)
        assertEquals("10000000/10000", info.sideData.single()["max_luminance"])
    }

    @Test fun probeArgumentsKeepFilePathAndBoundFrameInspection() {
        val input = "/storage/a b's.mp4"
        val args = probeArguments(input, sampleFrames = true)
        assertEquals(listOf("-i", input), args.takeLast(2))
        assertEquals("%+#64", args[args.indexOf("-read_intervals") + 1])
        assertFalse("-show_frames" in probeArguments(input, sampleFrames = false))
    }

    @Test fun unsupportedAndCorruptInputsAreReportedSeparatelyFromCommandFailure() {
        assertThrows(SourceFormatException::class.java) { parseSource("not json") }
        assertThrows(SourceFormatException::class.java) { parseSource("""{"streams":[{"index":1,"codec_type":"audio"}]}""") }
        assertThrows(SourceProbeException::class.java) { decodeProbeResult(1, "{}") }
        assertThrows(SourceFormatException::class.java) { decodeProbeResult(0, "{}") }
    }

    @Test fun sampledUnequalTimestampsCanIdentifyVariableRate() {
        val info = parseSource("""{"streams":[{"index":1,"codec_type":"video","time_base":"1/1000"}],
          "frames":[{"stream_index":1,"best_effort_timestamp":0},{"stream_index":1,"best_effort_timestamp":40},
                    {"stream_index":1,"best_effort_timestamp":120}]}""")
        assertEquals(true, info.variableFrameRate)
    }

    @Test fun malformedNumbersAndFrameRateStayUnknown() {
        val info = parseSource("""{"format":{"duration":"N/A"},"streams":[{"codec_type":"video","index":3,"avg_frame_rate":"0/0","color_transfer":"unknown","bits_per_raw_sample":"0","pix_fmt":"unknown"}]}""")
        assertNull(info.durationMs)
        assertNull(info.transfer)
        assertNull(info.averageFrameRate)
        assertNull(info.bitDepth)
    }
}
