package top.xvii.zheguang.ui.encoding

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import top.xvii.zheguang.FFmpegLogger
import top.xvii.zheguang.encoding.*

internal data class StudioSource(val original: Uri, val imported: ImportedSource?, val info: SourceInfo?, val error: String? = null) {
    val name: String get() = imported?.displayName ?: original.lastPathSegment ?: "视频"
    val playbackUri: Uri get() = imported?.readUri ?: original
}
internal typealias StudioExport = ExportUpdate<StudioSource, EncodingSettings, ResolvedEncoding>

internal data class StudioState(
    val professional: Boolean = false, val settings: EncodingSettings = EncodingSettings(),
    val sources: List<StudioSource> = emptyList(), val selected: Int = 0,
    val capabilities: List<EncoderCapability> = emptyList(), val resolved: ResolvedEncoding? = null,
    val editing: EncodingSettings? = null, val conflict: String? = null, val conflictField: String? = null, val proposed: EncodingSettings? = null, val proposedIssue: String? = null,
    val history: List<StudioExport> = emptyList(), val imports: Int = 0, val busy: Boolean = false,
    val batchSize: Int = 0, val capabilityError: Boolean = false, val ready: Boolean = false, val folder: Uri? = null, val message: String? = null
) {
    val source get() = sources.getOrNull(selected)
}

/** Activity 持有一份编辑状态。导入、探测和导出在工作调度器中执行；编辑命令由主线程调用。 */
internal class EncodingViewModel(
    private val runtime: EncodingRuntime,
    private val worker: CoroutineDispatcher = Dispatchers.IO,
    initial: StudioState = StudioState()
) : ViewModel() {
    private val mutable = MutableStateFlow(initial)
    val state = mutable.asStateFlow()
    private val importMutex = Mutex()
    private var initialized = false
    private var checking: Job? = null
    private var previewRevision = 0L
    private var modeRevision = 0L
    private var batch: ExportCoordinator<StudioSource, EncodingSettings, ResolvedEncoding>? = null
    var receivedShare = false
        private set

    fun initialize() {
        if (initialized) return
        initialized = true
        mutable.update { it.copy(capabilityError = false) }
        val initialModeRevision = modeRevision
        viewModelScope.launch {
            try {
                val mode = withContext(worker) { runtime.readMode() }
                val capabilities = withContext(worker) { runtime.capabilities() }
                mutable.update { it.copy(professional = if (initialModeRevision == modeRevision) mode else it.professional,
                    ready = true, capabilities = capabilities) }
                inspect()
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { initialized = false; mutable.update { it.copy(capabilityError = true) }; failure("无法检测设备上的编码器", e) }
        }
    }

    fun mode(professional: Boolean) {
        modeRevision++
        mutable.update { it.copy(professional = professional) }
        runtime.rememberMode(professional)
    }

    fun importVideos(grants: List<InputGrant>, fromShare: Boolean = false, replace: Uri? = null) {
        if (grants.isEmpty()) return
        if (fromShare) receivedShare = true
        mutable.update { it.copy(imports = it.imports + grants.size) }
        viewModelScope.launch {
            importMutex.withLock {
                for (grant in grants) {
                    val source = withContext(worker) { runtime.read(grant) }
                    mutable.update { old ->
                        if (replace != null && source.error != null) {
                            return@update old.copy(imports = old.imports - 1, message = "${source.error}。仍使用之前的视频")
                        }
                        val sources = old.sources.toMutableList()
                        val slot = sources.indexOfFirst { it.original == replace }
                        val previous = sources.indexOfFirst { it.original == source.original }
                        when {
                            slot >= 0 -> {
                                sources[slot] = source
                                if (previous >= 0 && previous != slot) sources.removeAt(previous)
                            }
                            previous >= 0 -> sources[previous] = source
                            else -> sources.add(source)
                        }
                        old.copy(sources = sources, selected = sources.indexOfFirst { it.original == source.original },
                            imports = old.imports - 1, proposed = null, proposedIssue = null)
                    }
                }
                inspect()
            }
        }
    }

    fun select(index: Int) {
        if (index !in state.value.sources.indices) return
        mutable.update { it.copy(selected = index, proposed = null, proposedIssue = null) }
        inspect()
    }

    fun removeSelected() {
        val snapshot = state.value
        if (snapshot.source == null) return
        mutable.update { old ->
            val next = old.sources.filterIndexed { i, _ -> i != old.selected }
            old.copy(sources = next, selected = old.selected.coerceAtMost((next.size - 1).coerceAtLeast(0)),
                proposed = null, proposedIssue = null)
        }
        inspect()
    }

    fun edit(next: EncodingSettings) {
        val old = state.value
        if (next == (old.editing ?: old.settings)) return
        val source = old.source?.info
        if (source == null || !old.ready) {
            mutable.update { it.copy(settings = next) }
            inspect()
            return
        }
        checking?.cancel()
        val revision = ++previewRevision
        mutable.update { it.copy(editing = next, resolved = null) }
        checking = viewModelScope.launch {
            val inspected = withContext(worker) { runtime.inspect(next, source, old.capabilities) }
            if (revision != previewRevision) return@launch
            if (inspected.problem != null && inspected.problem != old.conflict) {
                mutable.update { it.copy(editing = null, proposed = next, proposedIssue = inspected.problem) }
            } else mutable.update { it.copy(settings = next, editing = null, resolved = inspected.plan, conflict = inspected.problem, conflictField = inspected.field) }
        }
    }

    fun confirmEdit(accept: Boolean) {
        val old = state.value
        mutable.update { it.copy(settings = if (accept) old.proposed ?: old.settings else old.settings,
            proposed = null, proposedIssue = null) }
        inspect()
    }

    fun folder(uri: Uri?) { mutable.update { it.copy(folder = uri) } }
    fun notify(message: String?) { mutable.update { it.copy(message = message) } }

    fun preset(save: Boolean) {
        val snapshot = state.value.settings
        viewModelScope.launch {
            try {
                if (save) { runtime.save(snapshot); notify("当前参数已保存为预设") }
                else edit(runtime.load())
            } catch (e: CancellationException) { throw e }
            catch (e: java.io.FileNotFoundException) {
                if (save) failure("无法保存预设", e) else notify("还没有预设。可在“预设”中保存当前参数。")
            }
            catch (e: Exception) { failure(if (save) "保存预设失败" else "读取预设失败", e) }
        }
    }

    fun export(range: PreviewRange?, all: Boolean = false) {
        val snapshot = state.value
        val inputs = if (all) snapshot.sources else listOfNotNull(snapshot.source)
        start(inputs, snapshot.settings, range)
    }

    fun retry(record: StudioExport) {
        val current = state.value.sources.firstOrNull { it.original == record.input.original } ?: record.input
        start(listOf(current), record.settings, record.range)
    }

    private fun start(inputs: List<StudioSource>, settings: EncodingSettings, range: PreviewRange?) {
        val snapshot = state.value
        if (inputs.isEmpty() || snapshot.busy || !snapshot.ready || snapshot.editing != null || snapshot.proposed != null) return
        val coordinator = runtime.coordinator(snapshot.capabilities, snapshot.folder)
        batch = coordinator
        mutable.update { it.copy(busy = true, batchSize = inputs.size) }
        viewModelScope.launch {
            try {
                withContext(worker) {
                    coordinator.run(inputs, settings, range) { record ->
                        mutable.update { old ->
                            val records = old.history.toMutableList()
                            val index = records.indexOfFirst { it.id == record.id }
                            if (index < 0) records.add(0, record) else records[index] = record
                            old.copy(history = records)
                        }
                    }
                }
            } finally { batch = null; mutable.update { it.copy(busy = false, batchSize = 0) } }
        }
    }

    fun cancel() {
        val active = batch ?: return
        active.cancel()
        if (state.value.batchSize > 1) notify("正在取消剩余任务，已完成的视频会保留")
    }

    private fun inspect() {
        checking?.cancel()
        val revision = ++previewRevision
        val snapshot = state.value
        val info = snapshot.source?.info
        mutable.update { it.copy(editing = null, resolved = null, conflict = snapshot.source?.error, conflictField = null) }
        if (info == null || !snapshot.ready) return
        checking = viewModelScope.launch {
            val inspected = withContext(worker) { runtime.inspect(snapshot.settings, info, snapshot.capabilities) }
            if (revision == previewRevision) mutable.update { it.copy(resolved = inspected.plan, conflict = inspected.problem, conflictField = inspected.field) }
        }
    }

    private fun failure(label: String, e: Exception) {
        FFmpegLogger.e(label, e)
        notify("$label，请重试")
    }

    override fun onCleared() {
        cancel()
        val appRuntime = runtime
        viewModelScope.coroutineContext[Job]?.invokeOnCompletion { appRuntime.close() }
        super.onCleared()
    }
}
