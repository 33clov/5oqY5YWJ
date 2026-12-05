package top.xvii.zheguang.encoding

import org.junit.Assert.*
import org.junit.Test

class EncoderCapabilitiesTest {
    @Test fun encoderHelpIdentifiesTheEncoderAndExactPixelFormats() {
        val help = "Encoder libx265 [libx265 H.265]:\n    Supported pixel formats: yuv420p yuv420p10le gray12le\n"
        assertEquals(setOf("yuv420p", "yuv420p10le", "gray12le"), encoderPixelFormats("libx265", help))
        assertTrue(encoderPixelFormats("libx264", help).isEmpty())
        assertTrue(encoderPixelFormats("libx265", "Unknown encoder").isEmpty())
    }

    @Test fun filterHelpMustIdentifyTheRequestedFilter() {
        assertTrue(filterAvailable("tonemap", "Filter tonemap\n    Inputs:"))
        assertFalse(filterAvailable("zscale", "Unknown filter 'zscale'"))
        assertFalse(filterAvailable("zscale", "Filter zscaler"))
    }
}
