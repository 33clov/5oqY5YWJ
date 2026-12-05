package top.xvii.zheguang.encoding

import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class EncodingSettingsTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun decimalBudgetHandlesRoundingInvalidAndWideInputs() {
        assertEquals(7_840_000L, videoBudgetBps(100_000_000, 2_000_000, 100_000))
        assertEquals(8000L, videoBudgetBps(Long.MAX_VALUE, 0, Long.MAX_VALUE))
        assertNull(videoBudgetBps(Long.MAX_VALUE, 0, 1))
        assertNull(videoBudgetBps(100, 100, 1000))
        assertNull(videoBudgetBps(100, -1, 1000))
        assertNull(videoBudgetBps(100, 10, 0))
        assertNull(videoBudgetBps(1, 0, 9000))
    }

    @Test fun trackRatesAndOverheadRoundUpAndUnknownRatesStayVisible() {
        assertEquals(1510L, estimateNonVideoBytes(1000, listOf(8000L, 1L), listOf(9L), 500))
        assertNull(estimateNonVideoBytes(1000, listOf(null), emptyList(), 500))
        assertNull(estimateNonVideoBytes(1000, emptyList(), listOf(null), 500))
        assertEquals(2510L, estimatedOutputBytes(8000, 1510, 1000))
        assertNull(estimatedOutputBytes(Long.MAX_VALUE, 1, Long.MAX_VALUE))
    }

    @Test fun roundTripAndReplacementPreserveOnlyIntent() = runBlocking {
        val file = File(folder.root, "preset.json")
        val store = EncodingPresetStore(file)
        val settings = EncodingSettings(goal = EncodingGoal.Quality(crf = 21.5),
            advanced = AdvancedSettings(peakBitrate = 12_000_000, bufferBits = 24_000_000, gop = 72))
        store.save(settings)
        assertEquals(settings, store.load())
        assertEquals(21.5, store.load().crfOverride)
        assertFalse(file.readText().contains("uri", ignoreCase = true))
        val next = settings.copy(goal = EncodingGoal.TargetSize(100_000_000))
        store.save(next)
        assertEquals(next, store.load())
        assertNull(next.crfOverride)
    }

    @Test fun futurePresetIsRejected() {
        val file = folder.newFile("future.json")
        file.writeText("""{"version":99,"settings":{}}""")
        assertThrows(IllegalArgumentException::class.java) { runBlocking { EncodingPresetStore(file).load() } }
    }
}
