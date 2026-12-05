package top.xvii.zheguang.encoding

import org.junit.Assert.*
import org.junit.Test

class ColorPipelineTest {
    @Test fun staticMetadataUsesX265UnitsPrimaryOrderAndBothLightValues() {
        val data = mapOf("red_x" to "34000/50000", "red_y" to "16000/50000",
            "green_x" to "13250/50000", "green_y" to "34500/50000", "blue_x" to "7500/50000",
            "blue_y" to "3000/50000", "white_point_x" to "15635/50000", "white_point_y" to "16450/50000",
            "max_luminance" to "1000/1", "min_luminance" to "1/10000")
        assertEquals("G(13250,34500)B(7500,3000)R(34000,16000)WP(15635,16450)L(10000000,1)", masteringDisplay(data))
        assertNull(masteringDisplay(data - "white_point_x"))
    }

    @Test fun toneMappingRunsInLinearLightAndWritesBt709() {
        val color = toneMappedColor()
        assertEquals("bt709", color.transfer)
        assertEquals(8, color.bitDepth)
        val chain = color.filters.joinToString(",")
        assertTrue(chain.indexOf("transfer=linear") in 0 until chain.indexOf("tonemap="))
        assertTrue(chain.indexOf("tonemap=") < chain.lastIndexOf("transfer=bt709"))
    }
}
