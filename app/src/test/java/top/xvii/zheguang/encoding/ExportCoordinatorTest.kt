package top.xvii.zheguang.encoding

import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ExportCoordinatorTest {
    @get:Rule val folder = TemporaryFolder()
    private data class Plan(val videoBitrate: Long, val gop: Int)
    private class Driver : ExportDriver<String, Int, Plan> {
        val intervals = mutableListOf<PreviewRange?>()
        val outputs = mutableListOf<File>()
        val probes = mutableListOf<String>()
        var pause: CompletableDeferred<Unit>? = null
        val started = CompletableDeferred<Unit>()
        var late: ((String, Long?) -> Unit)? = null
        var rejectOutput = false
        override suspend fun resolve(input: String, settings: Int): Plan {
            probes.add(input)
            require(input != "unsupported") { "位深不受支持" }
            return Plan(7_840_000, settings)
        }
        override suspend fun encode(input: String, plan: Plan, range: PreviewRange?, work: File, report: (String, Long?) -> Unit): File {
            late = report
            intervals.add(range)
            started.complete(Unit)
            pause?.await()
            report("编码中", 500)
            return File(work, "output.mp4").apply { writeText("sample"); outputs.add(this) }
        }
        override suspend fun verify(input: String, plan: Plan, range: PreviewRange?, file: File) {
            require(!rejectOutput && file.length() == 6L) { "输出探测失败" }
        }
        override fun publish(input: String, plan: Plan, range: PreviewRange?, file: File, guard: PublicationGuard) =
            guard.commit { requireNotNull(file.parentFile).name }
    }

    @Test fun previewAddsRangeWithoutChangingResolvedPlanAndKeepsSnapshot() = runTest {
        val driver = Driver()
        val events = mutableListOf<ExportUpdate<String, Int, Plan>>()
        suspend fun submit(gop: Int, range: PreviewRange?) {
            ExportCoordinator(folder.root, driver).run(listOf("original"), gop, range, events::add)
        }
        submit(48, PreviewRange(2000, 1000))
        submit(48, null)
        submit(12, null)
        val done = events.filter { it.phase == ExportPhase.DONE }
        assertEquals(3, done.size)
        assertEquals(done[0].plan, done[1].plan)
        assertTrue(done.all { it.outputBytes == 6L })
        assertNotEquals(done[0].uri, done[1].uri)
        assertEquals(48, done[0].plan?.gop)
        assertEquals(12, done[2].plan?.gop)
        assertEquals(listOf(PreviewRange(2000, 1000), null, null), driver.intervals)
        assertTrue(driver.outputs.none(File::exists))
    }

    @Test fun eachBatchItemResolvesIndependentlyAndFailureKeepsOthers() = runTest {
        val driver = Driver()
        val events = mutableListOf<ExportUpdate<String, Int, Plan>>()
        ExportCoordinator(folder.root, driver).run(listOf("a", "unsupported", "b"), 48, null, events::add)
        assertEquals(listOf("a", "unsupported", "b"), driver.probes)
        assertEquals(listOf("a", "b"), events.filter { it.phase == ExportPhase.DONE }.map { it.input })
        val failed = events.single { it.phase == ExportPhase.FAILED }
        assertEquals("无法准备源片或编码参数，请检查源片和设置。", failed.message)
        assertTrue(failed.details.contains("位深不受支持"))
    }

    @Test fun outputProbeFailureCleansStagingAndLateCallbacksCannotOverwriteTerminalState() = runTest {
        val driver = Driver().apply { rejectOutput = true }
        val events = mutableListOf<ExportUpdate<String, Int, Plan>>()
        ExportCoordinator(folder.root, driver).run(listOf("a"), 48, null, events::add)
        val final = events.last()
        assertEquals(ExportPhase.FAILED, final.phase)
        assertEquals("成片检查未通过，请查看详情与日志。", final.message)
        assertTrue(final.details.contains("输出探测失败"))
        assertNull(final.uri)
        assertNull(final.outputBytes)
        val count = events.size
        driver.late?.invoke("迟到的进度", 1000)
        assertEquals(count, events.size)
        assertTrue(driver.outputs.none(File::exists))
    }

    @Test fun cancelTwiceStopsDispatchAndPreservesTerminalState() = runTest {
        val driver = Driver().apply { pause = CompletableDeferred() }
        val coordinator = ExportCoordinator(folder.root, driver)
        val events = mutableListOf<ExportUpdate<String, Int, Plan>>()
        val batch = async { coordinator.run(listOf("a", "b"), 48, null, events::add) }
        driver.started.await()
        coordinator.cancel()
        coordinator.cancel()
        batch.await()
        assertEquals(listOf("a"), driver.probes)
        assertEquals(2, events.count { it.phase == ExportPhase.CANCELLED })
        assertTrue(events.none { it.phase == ExportPhase.DONE })
    }
}
