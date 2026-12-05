package top.xvii.zheguang.ui.encoding

import kotlin.math.abs
import top.xvii.zheguang.encoding.*

/** 核对输出探测值，只有容器、轨道、色彩和尺寸均符合已解析计划才允许发布。 */
internal fun verifyStudioOutput(source: SourceInfo, plan: ResolvedEncoding, expectedDuration: Long?) {
    val video = source.tracks.singleOrNull { it.type == "video" && !it.isAttachedPicture } ?: error("成片应包含一条视频轨")
    val codec = if (plan.mime == "video/avc") "h264" else "hevc"
    check(video.codec == codec) { "输出视频编码与设置不符" }
    check(source.displayWidth == plan.width && source.displayHeight == plan.height) { "输出显示尺寸与设置不符" }
    check(source.bitDepth == plan.color.bitDepth && source.pixelFormat == plan.color.pixelFormat) { "输出像素格式或位深与设置不符" }
    listOf(source.transfer to plan.color.transfer, source.primaries to plan.color.primaries,
        source.matrix to plan.color.matrix, source.range to plan.color.range).forEach { (actual, expected) ->
        if (expected != null) check(actual == expected) { "输出色彩标记与设置不符：需要 $expected，实际 $actual" }
    }
    val subs = plan.tracks.count { it.action == TrackAction.CopySubtitle }
    check(source.audioTracks.size == plan.tracks.size - subs && source.subtitleTracks.size == subs) { "输出轨道数量与设置不符" }
    check(plan.mux.format in source.formatName.orEmpty().split(',')) { "输出容器与设置不符" }
    val duration = source.durationMs ?: error("无法读取输出时长")
    check(duration > 0 && (expectedDuration == null || abs(duration - expectedDuration) <= 500)) { "成片时长与所选片段或整片时长不符" }
}

internal fun sourceDescription(input: StudioSource): String {
    val info = input.info ?: return input.error ?: "正在读取源片"
    val codec = info.tracks.firstOrNull { it.index == info.videoIndex }?.codec ?: "编码未知"
    val size = info.sizeBytes?.let { java.math.BigDecimal.valueOf(it, 6).setScale(2, java.math.RoundingMode.HALF_UP) }
    return listOf(
        listOfNotNull(codec, info.formatName, size?.let { "$it MB" }).joinToString(" · "),
        "${info.displayWidth ?: "?"} × ${info.displayHeight ?: "?"} · ${info.durationMs?.let { "${it / 1000.0} 秒" } ?: "时长未知"}",
        "帧率 ${readableRate(info.averageFrameRate)}${info.averageFrameRate?.takeIf { '/' in it }?.let { "（$it）" }.orEmpty()} · 旋转 ${info.rotation?.let { "$it°" } ?: "未知"} · 时基 ${info.timeBase ?: "未知"}",
        "${info.bitDepth?.let { "$it-bit" } ?: "位深未知"} · ${info.primaries ?: "色域未知"} · ${info.transfer ?: "传递函数未知"}",
        "${info.audioTracks.size} 条音轨 · ${info.subtitleTracks.size} 条字幕轨"
    ).joinToString("\n")
}

internal fun sourceAudioLabels(info: SourceInfo?): List<String> = info?.audioTracks.orEmpty().mapIndexed { i, track ->
    "音轨 ${i + 1} · ${track.codec ?: "未知"} ${track.language.orEmpty()}"
}
internal fun sourceSubtitleLabels(info: SourceInfo?): List<String> = info?.subtitleTracks.orEmpty().mapIndexed { i, track ->
    "字幕 ${i + 1} · ${track.codec ?: "未知"} ${track.language.orEmpty()}"
}

internal fun estimatedSizeSummary(source: SourceInfo, settings: EncodingSettings, plan: ResolvedEncoding?): String? {
    val rate = plan?.videoBitrate ?: return null
    val duration = source.durationMs ?: return null
    val budget = estimateTrackBudget(settings, source, 0).nonVideoBytes ?: return "部分轨道大小未知，无法估算总大小"
    val bytes = estimatedOutputBytes(rate, budget, duration) ?: return null
    val mb = java.math.BigDecimal.valueOf(bytes, 6)
        .divide(java.math.BigDecimal("0.99"), 2, java.math.RoundingMode.HALF_UP)
    return "预计成片大小 $mb MB（按 1% 封装开销估算）"
}
