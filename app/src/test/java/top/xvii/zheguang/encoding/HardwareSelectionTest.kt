package top.xvii.zheguang.encoding

import org.junit.Assert.*
import org.junit.Test

class HardwareSelectionTest {
    @Test fun cfrUsesRationalTicksAndVfrPreservesInputOffsets() {
        val cfr = FrameTimeline(1_000_000, 1_120_000, "30000/1001")
        assertTrue(cfr.accept(900_000).isEmpty())
        assertEquals(listOf(0L), cfr.accept(1_000_000))
        assertEquals(listOf(33_366L, 66_733L), cfr.accept(1_071_000))
        assertEquals(listOf(100_100L), cfr.finish(1_120_000))
        val vfr = FrameTimeline(20_000, null, null)
        assertEquals(listOf(600L), vfr.accept(20_600))
        assertEquals(listOf(16_555L), vfr.accept(36_555))
        assertTrue(vfr.accept(36_555).isEmpty())
    }
}
