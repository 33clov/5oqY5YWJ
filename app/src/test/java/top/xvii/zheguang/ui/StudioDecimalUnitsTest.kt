package top.xvii.zheguang.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import top.xvii.zheguang.ui.encoding.displayUnits
import top.xvii.zheguang.ui.encoding.parseUnits

class StudioDecimalUnitsTest {
    @Test fun convertsSecondsAndMegabitsWithoutRounding() {
        assertEquals(1L, parseUnits(".001", 3))
        assertEquals(3399L, parseUnits("3.399", 3))
        assertEquals(8_125_001L, parseUnits("8.125001", 6))
        assertEquals("8.125001", displayUnits(8_125_001, 6))
        assertEquals("3", displayUnits(3000, 3))
        assertEquals(Long.MAX_VALUE, parseUnits(displayUnits(Long.MAX_VALUE, 6), 6))
    }

    @Test fun rejectsUnrepresentableUnits() {
        listOf("-1", "1e3", "NaN", "", "0.0001", "9223372036854775.808").forEach {
            assertNull(it, parseUnits(it, 3))
        }
    }
}
