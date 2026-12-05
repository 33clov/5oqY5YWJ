package top.xvii.zheguang.encoding

import com.arthenica.ffmpegkit.ReturnCode
import java.io.File
import java.math.BigDecimal
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import top.xvii.zheguang.ffmpeg.FFmpegManager

/** 生成单遍完整导出的参数数组。输入输出路径保持独立元素，纯函数可在任意线程使用。 */
fun softwareArguments(plan: ResolvedEncoding, input: String, output: String): List<String> {
    require(!plan.rate.twoPass) { "两遍压制需要任务专属统计目录" }
    return softwarePasses(plan, input, output, "", null).single()
}

internal fun seconds(us: Long): String = BigDecimal.valueOf(us, 6).toPlainString()

internal fun softwarePasses(plan: ResolvedEncoding, input: String, output: String,
    directory: String, interval: EncodeInterval?): List<List<String>> {
    require(plan.hardware == null && plan.encoderName in setOf("libx264", "libx265"))
    val passes = if (plan.rate.twoPass) listOf(1, 2) else listOf(0)
    return passes.map { pass ->
        buildList {
            add("ffmpeg")
            interval?.let { addAll(listOf("-ss", seconds(it.startUs))) }
            addAll(listOf("-i", input, "-n", "-map", "0:${plan.videoStreamIndex}"))
            interval?.let { addAll(listOf("-t", seconds(it.endUs - it.startUs))) }
            addAll(videoOptions(plan))
            addAll(passOptions(plan, directory, pass))
            if (pass == 1) addAll(listOf("-an", "-sn", "-f", "null", "-")) else {
                addAll(trackOptions(plan.tracks, 0))
                addAll(muxOptions(plan.mux, output))
            }
        }
    }
}

private fun videoOptions(plan: ResolvedEncoding): List<String> = buildList {
    val color = plan.color
    val labels = listOfNotNull(color.primaries?.let { "color_primaries=$it" },
        color.transfer?.let { "color_trc=$it" }, color.matrix?.let { "colorspace=$it" },
        color.range?.let { "range=" + if (it == "pc") "full" else "limited" })
    val setParams = if (labels.isEmpty()) emptyList() else listOf("setparams=" + labels.joinToString(":"))
    val stripHdr = if (color.transfer == "bt709" && color.filters.any { it.startsWith("tonemap=") }) {
        listOf("MASTERING_DISPLAY_METADATA", "CONTENT_LIGHT_LEVEL", "DYNAMIC_HDR_PLUS")
            .map { "sidedata=mode=delete:type=$it" }
    } else emptyList()
    val filters = color.filters + stripHdr + "scale=${plan.width}:${plan.height}:flags=${plan.picture.scale}" + "setsar=1" + setParams
    addAll(listOf("-vf", filters.joinToString(","), "-c:v", plan.encoderName, "-pix_fmt", color.pixelFormat))
    plan.rate.crf?.let { addAll(listOf("-crf", it.toString())) }
    plan.rate.bitrate?.let { addAll(listOf("-b:v", it.toString())) }
    plan.rate.peak?.let { addAll(listOf("-maxrate", it.toString())) }
    plan.rate.buffer?.let { addAll(listOf("-bufsize", it.toString())) }
    val fps = plan.picture.frameRate
    if (fps == null) {
        // 使用输入流时间基，避免编码器按标称帧率舍入后合并相邻帧的显示时间。
        addAll(listOf("-fps_mode", "passthrough", "-enc_time_base:v", "-1"))
    } else {
        addAll(listOf("-fps_mode", "cfr", "-r", fps))
    }
    mapOf("-color_trc" to color.transfer, "-color_primaries" to color.primaries,
        "-colorspace" to color.matrix, "-color_range" to color.range).forEach { (key, value) ->
        value?.let { addAll(listOf(key, it)) }
    }
    addAll(plan.picture.codecOptions)
}

private fun passOptions(plan: ResolvedEncoding, directory: String, pass: Int): List<String> = buildList {
    val params = (plan.picture.privateOptions + plan.color.hdrParams).toMutableList()
    if (pass > 0) {
        val stats = File(directory, "video-pass").path.replace(File.separatorChar, '/')
        if (plan.encoderName == "libx265") {
            params += "pass=$pass"
            params += "stats=" + stats.replace(":", "\\:")
        } else {
            addAll(listOf("-pass", pass.toString(), "-passlogfile", stats))
        }
    }
    if (params.isNotEmpty()) {
        addAll(listOf(if (plan.encoderName == "libx265") "-x265-params" else "-x264-params", params.joinToString(":")))
    }
}

internal fun trackOptions(tracks: List<OutputTrack>, input: Int): List<String> = buildList {
    var audio = 0
    var subtitle = 0
    for (track in tracks) {
        addAll(listOf("-map", "$input:${track.index}"))
        when (val action = track.action) {
            TrackAction.CopySubtitle -> addAll(listOf("-c:s:${subtitle++}", "copy"))
            TrackAction.CopyAudio -> addAll(listOf("-c:a:${audio++}", "copy"))
            is TrackAction.Aac -> {
                addAll(listOf("-c:a:$audio", "aac", "-b:a:$audio", action.bitrate.toString()))
                action.sampleRate?.let { addAll(listOf("-ar:a:$audio", it.toString())) }
                action.channels?.let { addAll(listOf("-ac:a:$audio", it.toString())) }
                audio++
            }
        }
    }
}

internal fun muxOptions(mux: MuxOptions, output: String): List<String> = buildList {
    if (mux.format == "mp4" && mux.fastStart) addAll(listOf("-movflags", "+faststart"))
    addAll(listOf("-map_chapters", "-1", "-f", mux.format, output))
}

internal fun BackendRequest.scratch(): File {
    require(input.isFile && input.canRead()) { "源片不可读" }
    require(!output.exists()) { "暂存输出已存在" }
    require(workDirectory.isDirectory || workDirectory.mkdirs()) { "任务暂存目录不可写" }
    return File(workDirectory, UUID.randomUUID().toString()).also { check(it.mkdir()) { "无法创建编码目录" } }
}

internal suspend fun FFmpegManager.checked(args: List<String>) {
    val session = executeArguments(args)
    check(ReturnCode.isSuccess(session.returnCode)) { "FFmpeg ${session.returnCode}: ${session.output.orEmpty().takeLast(2048)}" }
}

/** 使用安装包内 FFmpeg 执行单遍或两遍压制。统计文件位于当前调用独占的子目录。 */
class SoftwareEncoder(private val manager: FFmpegManager) : EncodingBackend {
    override suspend fun encode(request: BackendRequest): BackendResult = withContext(Dispatchers.IO) {
        val scratch = request.scratch()
        softwarePasses(request.plan, request.input.absolutePath, request.output.absolutePath,
            scratch.absolutePath, request.interval).forEach { manager.checked(it) }
        verifyColor(manager, request.output, request.plan.color)
        BackendResult(request.output, request.plan.encoderName)
    }
}
