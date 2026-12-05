package top.xvii.zheguang.ui

import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.mockito.Mockito
import top.xvii.zheguang.encoding.*
import top.xvii.zheguang.ui.encoding.*

@OptIn(ExperimentalCoroutinesApi::class)
class EncodingViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val runtime = Mockito.mock(EncodingRuntime::class.java)
    @Before fun setup() = Dispatchers.setMain(dispatcher)
    @After fun teardown() = Dispatchers.resetMain()

    @Test fun modeAndResolutionEditsPreserveSourceSizeAndGop() = runTest(dispatcher) {
        val uri = Mockito.mock(Uri::class.java)
        val source = StudioSource(uri, null, null)
        val model = EncodingViewModel(runtime, dispatcher, StudioState(sources = listOf(source)))
        model.edit(model.state.value.settings.copy(goal = EncodingGoal.TargetSize(100_000_000)))
        model.mode(true)
        model.edit(model.state.value.settings.copy(advanced = AdvancedSettings(gop = 48)))
        model.mode(false)
        model.edit(model.state.value.settings.copy(size = PictureSize.Fixed(640, 360)))
        advanceUntilIdle()
        val after = model.state.value
        assertSame(uri, after.sources.single().original)
        assertEquals(48, after.settings.advanced.gop)
        assertEquals(EncodingGoal.TargetSize(100_000_000), after.settings.goal)
        assertEquals(PictureSize.Fixed(640, 360), after.settings.size)
    }

    @Test fun incompatibleChangeRequiresConfirmationAndRetainsAdvancedFields() = runTest(dispatcher) {
        val uri = Mockito.mock(Uri::class.java)
        val source = SourceInfo(videoIndex = 0, bitDepth = 10)
        val old = EncodingSettings(advanced = AdvancedSettings(gop = 48))
        val proposed = old.copy(backend = BackendPreference.Hardware("eight-bit"))
        Mockito.`when`(runtime.inspect(proposed, source, emptyList())).thenReturn(StudioInspection(null, "位深不兼容"))
        Mockito.`when`(runtime.inspect(old, source, emptyList())).thenReturn(StudioInspection(null, null))
        val model = EncodingViewModel(runtime, dispatcher, StudioState(settings = old,
            sources = listOf(StudioSource(uri, null, source)), ready = true))
        model.edit(proposed)
        advanceUntilIdle()
        assertEquals(old, model.state.value.settings)
        assertEquals("位深不兼容", model.state.value.proposedIssue)
        model.confirmEdit(false)
        advanceUntilIdle()
        assertEquals(old, model.state.value.settings)
        model.edit(proposed)
        advanceUntilIdle()
        model.confirmEdit(true)
        advanceUntilIdle()
        assertEquals(proposed, model.state.value.settings)
        assertEquals(48, model.state.value.settings.advanced.gop)
        assertEquals("位深不兼容", model.state.value.conflict)
    }

    @Test fun replacementFailureKeepsOriginalBatchAndReportsError() = runTest(dispatcher) {
        val original = Mockito.mock(Uri::class.java)
        val input = InputGrant(Mockito.mock(Uri::class.java), 1)
        val first = StudioSource(original, null, null)
        Mockito.`when`(runtime.read(input)).thenReturn(StudioSource(input.uri, null, null, "读取失败"))
        val model = EncodingViewModel(runtime, dispatcher, StudioState(sources = listOf(first)))
        model.importVideos(listOf(input), replace = original)
        advanceUntilIdle()
        assertEquals(listOf(first), model.state.value.sources)
        assertEquals(0, model.state.value.imports)
        assertEquals("读取失败。仍使用之前的视频", model.state.value.message)
    }

    @Test fun exactCrfSurvivesChangingEditorAndPersistsMode() = runTest(dispatcher) {
        val model = EncodingViewModel(runtime, dispatcher)
        model.mode(true)
        model.edit(model.state.value.settings.copy(goal = EncodingGoal.Quality(crf = 21.5)))
        val before = model.state.value.settings
        model.mode(false)
        advanceUntilIdle()
        assertSame(before, model.state.value.settings)
        assertEquals(21.5, model.state.value.settings.crfOverride)
        Mockito.verify(runtime).rememberMode(false)
    }
}
