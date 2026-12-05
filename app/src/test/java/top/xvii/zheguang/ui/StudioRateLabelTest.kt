package top.xvii.zheguang.ui

import org.junit.Assert.assertEquals
import org.junit.Test
import top.xvii.zheguang.ui.encoding.readableRate

class StudioRateLabelTest {
    @Test fun displaysProbeFractionsWithUnits() {
        assertEquals("29.97 fps", readableRate("30000/1001"))
        assertEquals("24.00 fps", readableRate("24"))
    }

    @Test fun missingOrInvalidProbeRateIsUnknown() {
        listOf(null, "", "0/0", "2/0", "n/a", "1/2/3", "-1", "Infinity").forEach {
            assertEquals("—", readableRate(it))
        }
    }
}
