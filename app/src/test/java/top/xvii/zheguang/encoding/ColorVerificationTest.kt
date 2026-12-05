package top.xvii.zheguang.encoding

import org.junit.Assert.*
import org.junit.Test

class ColorVerificationTest {
    @Test fun mismatchedTransferAndMissingLightMetadataFailVerification() {
        val keep = ResolvedColor("yuv420p10le", 10, "smpte2084", "bt2020", "bt2020nc", "tv",
            hdrParams = listOf("max-cll=1000,400"))
        val fields = mapOf("pix_fmt" to "yuv420p10le", "color_transfer" to "smpte2084",
            "color_primaries" to "bt2020", "color_space" to "bt2020nc", "color_range" to "tv")
        val side = listOf(mapOf("side_data_type" to "Content light level metadata", "max_content" to "1000",
            "max_average" to "400"))
        assertTrue(colorDifferences(keep, fields, side).isEmpty())
        assertTrue(colorDifferences(keep, fields, emptyList()).isNotEmpty())
        assertTrue(colorDifferences(keep, fields + ("color_transfer" to "bt709"), side).isNotEmpty())
        val sdr = mapOf("pix_fmt" to "yuv420p", "color_transfer" to "bt709", "color_primaries" to "bt709",
            "color_space" to "bt709", "color_range" to "tv")
        assertTrue(colorDifferences(toneMappedColor(), sdr, emptyList()).isEmpty())
        assertTrue(colorDifferences(toneMappedColor(), sdr, side).isNotEmpty())
        val hdr10plus = listOf(mapOf("side_data_type" to "HDR Dynamic Metadata SMPTE2094-40"))
        assertTrue(colorDifferences(toneMappedColor(), sdr, hdr10plus).isNotEmpty())
    }
}
