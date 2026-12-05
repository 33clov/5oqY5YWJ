package top.xvii.zheguang.encoding

import org.junit.Assert.*
import org.junit.Test

class ExecutionOptionsTest {
    @Test fun softwareRejectsUnsupportedTierAndChecksRateBufferTogether() {
        assertEquals("tier", assertThrows(InvalidChoice::class.java) {
            softwarePicture(AdvancedSettings(tier = "high"), false, null, EncoderRate(crf = 20.0))
        }.problem.field)
        assertEquals("bufferBits", assertThrows(InvalidChoice::class.java) {
            softwarePicture(AdvancedSettings(), false, null, EncoderRate(bitrate = 1_000_000, peak = 2_000_000))
        }.problem.field)
    }

    @Test fun dynamicInputRequiresChoiceAndHdrPreserveBypassesEightBitSurface() {
        val c = EncoderCapability("libx265", "video/hevc", EncoderKind.Software,
            setOf("yuv420p", "yuv420p10le"), setOf("zscale", "tonemap"))
        val src = SourceColorFacts("yuv420p10le", 10, "bt2020", "smpte2084", "bt2020nc", "tv", false, null, null)
        assertEquals("smpte2084", resolveColor(c, ColorSettings(), src).transfer)
        assertThrows(InvalidChoice::class.java) { resolveColor(c, ColorSettings(), src.copy(dynamic = true)) }
        assertEquals("bt709", resolveColor(c, ColorSettings(hdr = HdrMode.TO_SDR), src.copy(dynamic = true)).transfer)
        assertThrows(InvalidChoice::class.java) { resolveColor(c.copy(pixels = setOf("yuv420p")), ColorSettings(), src) }
    }
}
