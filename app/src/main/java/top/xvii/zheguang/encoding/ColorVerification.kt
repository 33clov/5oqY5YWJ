package top.xvii.zheguang.encoding

import java.io.File
import top.xvii.zheguang.ffmpeg.FFmpegManager

internal fun isDynamicHdr(type: String?): Boolean = type != null &&
    listOf("HDR10+", "SMPTE2094", "2094-40", "DOVI", "Dolby Vision", "HDR Vivid").any { type.contains(it, true) }

internal fun colorDifferences(expected: ResolvedColor, stream: Map<String, String>,
    sideData: List<Map<String, String>>): List<String> = buildList {
    val tags = mapOf("pix_fmt" to expected.pixelFormat, "color_transfer" to expected.transfer,
        "color_primaries" to expected.primaries, "color_space" to expected.matrix, "color_range" to expected.range)
    for ((key, value) in tags) if (value != null && stream[key] != value) add("$key: ${stream[key]} / $value")
    val actual = sideData.mapNotNull { side ->
        when (side["side_data_type"]) {
            "Mastering display metadata" -> masteringDisplay(side)?.let { "master-display=$it" }
            "Content light level metadata" -> "max-cll=${side["max_content"]},${side["max_average"]}"
            else -> null
        }
    }.toSet()
    addAll(expected.hdrParams - actual)
    if (expected.transfer == "bt709" && expected.filters.any { it.startsWith("tonemap=") } &&
        (actual.isNotEmpty() || sideData.any { isDynamicHdr(it["side_data_type"]) })) {
        add("转 SDR 成片仍带 HDR 元数据")
    }
}

internal suspend fun verifyColor(manager: FFmpegManager, file: File, expected: ResolvedColor) {
    if (expected.bitDepth <= 8 && expected.filters.isEmpty() && expected.hdrParams.isEmpty()) return
    val info = manager.probeSource(file.absolutePath)
    val tags = listOf("pix_fmt" to info.pixelFormat, "color_transfer" to info.transfer, "color_space" to info.matrix,
        "color_range" to info.range, "color_primaries" to info.primaries).mapNotNull { (key, value) ->
        value?.let { key to it }
    }.toMap()
    val differences = colorDifferences(expected, tags, info.sideData)
    check(differences.isEmpty()) { "成片色彩与任务配置不符：${differences.joinToString()}" }
}
