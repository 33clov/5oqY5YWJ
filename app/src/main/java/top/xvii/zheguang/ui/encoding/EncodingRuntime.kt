package top.xvii.zheguang.ui.encoding

import android.content.Context
import android.net.Uri
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.Executors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.collect
import top.xvii.zheguang.FFmpegLogger
import top.xvii.zheguang.encoding.*
import top.xvii.zheguang.encoding.hardware.HardwareEncoder
import top.xvii.zheguang.encoding.hardware.hardwareCapabilities
import top.xvii.zheguang.ffmpeg.FFmpegManager

internal data class StudioInspection(val plan: ResolvedEncoding?, val problem: String?, val field: String? = null)

/** 连接系统授权、源片探测、真实编码后端、预设及发布目标。文件与原生操作在 IO 线程运行。 */
internal class EncodingRuntime(private val context: Context) {
    private data class LastResolution(val settings: EncodingSettings, val source: SourceInfo,
        val candidates: List<EncoderCapability>, val result: StudioInspection)
    private var lastResolution: LastResolution? = null
    private val access = SourceAccess(context)
    private val owned = java.util.concurrent.ConcurrentHashMap.newKeySet<ImportedSource>()
    private val session = File(context.cacheDir, "encoding-workspace/${UUID.randomUUID()}")
    private val prefs by lazy { context.getSharedPreferences("encoding-studio", Context.MODE_PRIVATE) }
    private val store = EncodingPresetStore(File(context.filesDir, "encoding-preset.json"))

    fun readMode() = prefs.getBoolean("professional", false)
    fun rememberMode(pro: Boolean) { prefs.edit().putBoolean("professional", pro).apply() }

    suspend fun capabilities(): List<EncoderCapability> {
        val manager = FFmpegManager(context)
        return native.withLock { hardwareCapabilities() + softwareCapabilities(manager) }
    }

    suspend fun read(grant: InputGrant): StudioSource {
        var source: ImportedSource? = null
        return try {
            val input = access.prepare(grant.uri, grant.flags)
            owned.add(input)
            source = input
            StudioSource(grant.uri, input, inspectFile(access.fileForRead(input)))
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            FFmpegLogger.e("源片导入失败", e)
            StudioSource(grant.uri, source, null, if (e is SourceUnavailableException) e.message ?: "无法打开所选视频，请重新选片" else "无法读取视频信息，请重新选择可播放的视频")
        }
    }

    private suspend fun inspectFile(file: File) = native.withLock { FFmpegManager(context).probeSource(file.path) }

    @Synchronized
    fun inspect(settings: EncodingSettings, source: SourceInfo, capabilities: List<EncoderCapability>): StudioInspection {
        lastResolution?.let { previous ->
            if (previous.settings == settings && previous.source == source && previous.candidates === capabilities) return previous.result
        }
        val result = try {
            when (val result = resolve(settings, source, capabilities)) {
                is Resolution.Ready -> StudioInspection(result.plan, null)
                is Resolution.Conflict -> StudioInspection(null,
                    (listOf("${conflictLabel(result.field)}：${result.reason}") + result.suggestions).joinToString("\n"), result.field)
            }
        } catch (error: Exception) {
            FFmpegLogger.e("解析编码配置失败", error)
            StudioInspection(null, "无法计算输出参数，请检查设置后重试")
        }
        lastResolution = LastResolution(settings, source, capabilities, result)
        return result
    }

    suspend fun save(settings: EncodingSettings) = store.save(settings)
    suspend fun load(): EncodingSettings = store.load()

    fun coordinator(candidates: List<EncoderCapability>, folder: Uri?): ExportCoordinator<StudioSource, EncodingSettings, ResolvedEncoding> {
        val driver = object : ExportDriver<StudioSource, EncodingSettings, ResolvedEncoding> {
            override suspend fun resolve(input: StudioSource, settings: EncodingSettings): ResolvedEncoding {
                val source = input.imported ?: throw IOException(input.error ?: "源片不可读，请重新选片")
                val full = inspectFile(access.fileForRead(source))
                val checked = inspect(settings, full, candidates)
                return checked.plan ?: throw IllegalArgumentException(checked.problem ?: "无法解析编码设置")
            }

            override suspend fun encode(input: StudioSource, plan: ResolvedEncoding, range: PreviewRange?, work: File, report: (String, Long?) -> Unit): File {
                val manager = FFmpegManager(context)
                val encoder = if (plan.hardware != null) HardwareEncoder(manager) else SoftwareEncoder(manager)
                val output = File(work, if (plan.mux.format == "mp4") "output.mp4" else "output.mkv")
                val interval = range?.let {
                    val duration = input.info?.durationMs
                    require(it.startMs + it.durationMs <= (duration ?: Long.MAX_VALUE / 1000)) { "预览片段超出源片时长" }
                    EncodeInterval(Math.multiplyExact(it.startMs, 1000), Math.multiplyExact(it.startMs + it.durationMs, 1000))
                }
                val request = BackendRequest(plan, access.fileForRead(requireNotNull(input.imported)), output, work, interval)
                val setup = listOfNotNull(plan.encoderName, plan.hardware?.toString()).joinToString("\n")
                report(setup, null)
                return coroutineScope {
                    val commands = java.util.Collections.synchronizedSet(linkedSetOf<String>())
                    val logJob = launch(start = CoroutineStart.UNDISPATCHED) {
                        manager.outputLogs.collect { list -> commands.addAll(list.filter { it.contains("执行命令:") }) }
                    }
                    val progressJob = launch(start = CoroutineStart.UNDISPATCHED) {
                        manager.commandState.collect { progress ->
                            if (progress is FFmpegManager.CommandState.Progress) report(setup, progress.time)
                        }
                    }
                    try {
                        val result = native.withLock { encoder.encode(request) }
                        check(result.encoderName == plan.encoderName) { "实际编码器与执行设置不一致" }
                        result.file
                    } finally {
                        progressJob.cancel()
                        logJob.cancel()
                        val logs = manager.outputLogs.value
                        commands.addAll(logs.filter { it.contains("执行命令:") })
                        val ran = synchronized(commands) { commands.toList() }
                        report((listOf(setup) + ran + logs.takeLast(30)).joinToString("\n").take(16000), null)
                    }
                }
            }

            override suspend fun verify(input: StudioSource, plan: ResolvedEncoding, range: PreviewRange?, file: File) {
                verifyStudioOutput(inspectFile(file), plan, range?.durationMs ?: input.info?.durationMs)
            }

            override fun publish(input: StudioSource, plan: ResolvedEncoding, range: PreviewRange?, file: File, guard: PublicationGuard): String {
                if (range == null) return ExportDestination(context).publish(file, folder, input.name, guard).toString()
                val previews = File(session, "previews")
                check(previews.isDirectory || previews.mkdirs()) { "无法创建预览文件夹" }
                val destination = File(previews, "${UUID.randomUUID()}.${file.extension}")
                return guard.commit {
                    check(!destination.exists() && file.renameTo(destination)) { "无法保存预览片段" }
                    Uri.fromFile(destination).toString()
                }
            }
        }
        return ExportCoordinator(File(session, "jobs"), driver)
    }

    fun close() {
        cleanup.execute {
            kotlinx.coroutines.runBlocking {
                for (source in owned) {
                    try { access.discard(source) }
                    catch (error: IOException) { FFmpegLogger.e("清理源片副本失败", error) }
                }
            }
            if (session.exists() && !session.deleteRecursively()) FFmpegLogger.e("清理编码会话暂存区失败")
        }
    }

    private companion object {
        val native = Mutex()
        val cleanup = Executors.newSingleThreadExecutor()
    }
}

/** 将解析器的字段标识转换为参数页名称。 */
internal fun conflictLabel(field: String): String = when (field) {
    "goal", "videoBitrate" -> "编码目标"
    "backend" -> "编码方式"
    "bufferBits" -> "VBV 缓冲区"
    "peakBitrate" -> "峰值码率"
    "format" -> "视频格式"
    "size" -> "输出分辨率"
    "frameRate" -> "帧率"
    "twoPass" -> "两遍编码"
    "hardwareQuality" -> "硬件画质（CQ）"
    "hardwareRateControl" -> "硬件码率控制"
    "crf" -> "恒定画质（CRF）"
    "audio" -> "音轨"
    "subtitles" -> "字幕"
    "hdr" -> "HDR 处理"
    "color" -> "色彩参数"
    "bitDepth" -> "位深与像素格式"
    "primaries" -> "色域"
    "transfer" -> "传递函数"
    "matrix" -> "色彩矩阵"
    "range" -> "色彩范围"
    "scaleAlgorithm" -> "缩放算法"
    "gop" -> "关键帧间隔（GOP）"
    "bFrames" -> "B 帧"
    "referenceFrames" -> "参考帧"
    "sceneCut" -> "场景切换阈值"
    "aqMode" -> "自适应量化（AQ）模式"
    "aqStrength" -> "自适应量化（AQ）强度"
    "preset" -> "速度预设（Preset）"
    "tune" -> "内容调优（Tune）"
    "tier" -> "码率等级（Tier）"
    "level" -> "编码级别（Level）"
    "profile" -> "编码规格（Profile）"
    else -> "编码参数"
}
