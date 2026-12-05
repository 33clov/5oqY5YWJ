package top.xvii.zheguang.encoding

import java.io.IOException
import java.math.RoundingMode
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.*

/** FFprobe 进程未正常完成，message 含实际退出码及诊断。 */
class SourceProbeException(message: String) : IOException(message)

/** FFprobe 成功但输出缺少可用视频信息。 */
class SourceFormatException(message: String, cause: Throwable? = null) : IOException(message, cause)

internal fun decodeProbeResult(exitCode: Int?, output: String?): SourceInfo {
    if (exitCode != 0) throw SourceProbeException("FFprobe 退出码 $exitCode，${output.orEmpty().takeLast(500)}")
    return parseSource(output.orEmpty())
}

/** 解析 FFprobe JSON，返回主视频、轨道以及可取得的画面和色彩信息；结构无效时抛出 [SourceFormatException]。任意线程可调用。 */
fun parseSource(json: String): SourceInfo {
    val root = try {
        Json.parseToJsonElement(json) as? JsonObject
    } catch (error: SerializationException) {
        throw SourceFormatException("源信息 JSON 格式无效", error)
    } ?: throw SourceFormatException("源信息缺少 JSON 对象")
    val streams = root.objects("streams")
    val tracks = streams.map { it.toTrack() }
    if (tracks.distinctBy { it.index }.size != tracks.size) throw SourceFormatException("源流索引重复")
    val videos = tracks.filter { it.type == "video" && !it.isAttachedPicture }
    val primary = videos.firstOrNull { it.isDefault } ?: videos.firstOrNull()
        ?: throw SourceFormatException("素材缺少视频流")
    val video = streams[tracks.indexOf(primary)]
    val streamSideData = video.objects("side_data_list")
    val frameSideData = root.objects("frames").filter { it.int("stream_index") == primary.index }
        .flatMap { it.objects("side_data_list") }
    val rotation = streamSideData.firstNotNullOfOrNull { it.int("rotation") }
        ?: video.obj("tags")?.int("rotate")
    val width = video.positiveInt("width")
    val height = video.positiveInt("height")
    val aspect = video.ratio("sample_aspect_ratio", ':')
    val squarePixelWidth = if (aspect == null) width else width?.let {
        val (num, den) = aspect.split(':').map(String::toLong)
        (it.toBigDecimal() * num.toBigDecimal()).divide(den.toBigDecimal(), 0, RoundingMode.HALF_UP)
            .takeIf { value -> value.signum() > 0 && value <= Int.MAX_VALUE.toBigDecimal() }?.toInt()
    }
    val angle = ((rotation ?: 0) % 360 + 360) % 360
    val format = root.obj("format")
    val pixFmt = video.value("pix_fmt")
    return SourceInfo(
        videoIndex = primary.index, tracks = tracks, formatName = format?.value("format_name"),
        sizeBytes = format?.long("size")?.takeIf { it >= 0 },
        durationMs = format?.millis("duration") ?: tracks.singleOrNull()?.durationMs,
        width = width, height = height, rotation = rotation, sampleAspectRatio = aspect,
        displayWidth = when (angle) { 0, 180 -> squarePixelWidth; 90, 270 -> height; else -> null },
        displayHeight = when (angle) { 0, 180 -> height; 90, 270 -> squarePixelWidth; else -> null },
        averageFrameRate = video.ratio("avg_frame_rate"), nominalFrameRate = video.ratio("r_frame_rate"),
        timeBase = primary.timeBase, startPts = primary.startPts,
        variableFrameRate = observedVariableFrameRate(root.objects("frames"), primary.index),
        bitDepth = video.positiveInt("bits_per_raw_sample") ?: pixelDepth(pixFmt),
        pixelFormat = pixFmt, primaries = video.value("color_primaries"), transfer = video.value("color_transfer"),
        matrix = video.value("color_space"), range = video.value("color_range"),
        sideData = (streamSideData + frameSideData).distinct().map { entry ->
            entry.mapValues { (_, v) -> (v as? JsonPrimitive)?.contentOrNull ?: v.toString() }
        }
    )
}

private fun JsonObject.toTrack(): SourceTrack {
    val index = int("index")?.takeIf { it >= 0 } ?: throw SourceFormatException("源流缺少有效索引")
    val type = value("codec_type") ?: throw SourceFormatException("流 $index 缺少类型")
    val tags = obj("tags")
    val disposition = obj("disposition")
    return SourceTrack(index, type, codec = value("codec_name"), language = tags?.value("language"),
        bitrate = long("bit_rate")?.takeIf { it > 0 }, channels = positiveInt("channels"),
        sampleRate = positiveInt("sample_rate"), durationMs = millis("duration"),
        sizeBytes = tags?.long("NUMBER_OF_BYTES")?.takeIf { it >= 0 }, timeBase = ratio("time_base"),
        startPts = long("start_pts"), isDefault = disposition?.int("default") == 1,
        isAttachedPicture = disposition?.int("attached_pic") == 1)
}

private fun JsonObject.obj(key: String) = this[key] as? JsonObject
private fun JsonObject.objects(key: String) = (this[key] as? JsonArray)?.filterIsInstance<JsonObject>().orEmpty()
private fun JsonObject.value(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull
    ?.takeUnless { it.isBlank() || it in setOf("N/A", "unknown", "unspecified") }
private fun JsonObject.int(key: String) = value(key)?.toIntOrNull()
private fun JsonObject.positiveInt(key: String) = int(key)?.takeIf { it > 0 }
private fun JsonObject.long(key: String) = value(key)?.toLongOrNull()
private fun JsonObject.millis(key: String): Long? {
    val seconds = value(key)?.toBigDecimalOrNull() ?: return null
    if (seconds.signum() <= 0 || seconds > Long.MAX_VALUE.toBigDecimal().movePointLeft(3)) return null
    return seconds.movePointRight(3).toLong().takeIf { it > 0 }
}
private fun JsonObject.ratio(key: String, separator: Char = '/'): String? = value(key)?.takeIf {
    val parts = it.split(separator)
    parts.size == 2 && parts.all { part -> (part.toLongOrNull() ?: 0L) > 0L }
}

private val planarDepth = Regex("""(?:yuva?\d{3}p|gbrap?|gbrp|gray)(9|10|12|14|16)(?:le|be)""")
private fun pixelDepth(format: String?): Int? = when (format) {
    "yuv420p", "yuv422p", "yuv444p", "yuvj420p", "yuvj422p", "yuvj444p",
    "nv12", "nv21", "rgb24", "bgr24", "rgba", "bgra", "gray" -> 8
    "p010le", "p010be" -> 10
    "p016le", "p016be" -> 16
    else -> format?.let { planarDepth.matchEntire(it)?.groupValues?.get(1)?.toInt() }
}

/** 采样时相邻 PTS 的间距相差超过一个时基刻度才报告可变帧率；有限前缀无法确认全片恒定。 */
private fun observedVariableFrameRate(frames: List<JsonObject>, streamIndex: Int): Boolean? {
    val timestamps = frames.filter { it.int("stream_index") == streamIndex }.map { it.long("best_effort_timestamp") }
    if (timestamps.size < 3 || timestamps.any { it == null }) return null
    val intervals = timestamps.filterNotNull().zipWithNext { first, next -> next.toBigInteger() - first.toBigInteger() }
    if (intervals.any { it.signum() <= 0 }) return null
    return true.takeIf { intervals.max() - intervals.min() > java.math.BigInteger.ONE }
}

internal fun probeArguments(input: String, sampleFrames: Boolean): List<String> = buildList {
    addAll(listOf("-v", "error", "-show_format", "-show_streams"))
    if (sampleFrames) {
        addAll(listOf("-read_intervals", "%+#64", "-show_frames", "-show_entries",
            "frame=stream_index,best_effort_timestamp:frame_side_data=side_data_type"))
    }
    addAll(listOf("-of", "json=compact=1", "-i", input))
}
