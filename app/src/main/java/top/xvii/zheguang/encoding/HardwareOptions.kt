package top.xvii.zheguang.encoding

import android.media.MediaCodecInfo.CodecProfileLevel as P
import android.media.MediaCodecInfo.EncoderCapabilities as Modes
import android.os.Build

internal fun deviceFormat(c: EncoderCapability, settings: EncodingSettings, fps: Double, rate: EncoderRate): HardwareFormat {
    val h = requireNotNull(c.hardware)
    val a = settings.advanced
    val unavailable = mapOf("preset" to a.preset, "tune" to a.tune, "referenceFrames" to a.referenceFrames,
        "sceneCut" to a.sceneCut, "aqMode" to a.aqMode, "aqStrength" to a.aqStrength,
        "peakBitrate" to a.peakBitrate, "bufferBits" to a.bufferBits).filterValues { it != null }
    for ((field, _) in unavailable) demand(false, field, "当前硬件编码器无法确认是否支持此参数", "将此项恢复为自动", "改用软件")
    demand(!a.twoPass, "twoPass", "当前硬件编码器仅支持单遍编码", "关闭两遍编码", "改用软件")
    demand(a.scaleAlgorithm in setOf(null, "bilinear"), "scaleAlgorithm", "硬件缩放使用双线性采样", "选择 bilinear")
    demand(a.gop == null || a.gop > 0, "gop", "GOP 必须为正数", "调整 GOP")
    val quality = settings.goal as? EncodingGoal.Quality
    val mode = when {
        quality != null -> Modes.BITRATE_MODE_CQ
        a.hardwareRateControl == HardwareRateControl.CBR -> Modes.BITRATE_MODE_CBR
        a.hardwareRateControl == HardwareRateControl.VBR || Modes.BITRATE_MODE_VBR in h.modes -> Modes.BITRATE_MODE_VBR
        else -> Modes.BITRATE_MODE_CBR
    }
    demand(quality == null || a.hardwareRateControl == null, "hardwareRateControl",
        "恒定画质与指定的码率模式冲突", "清除码率模式", "使用平均码率")
    demand(mode in h.modes, "goal", "设备没有报告所需的码率控制模式", "更改编码目标", "改用软件")
    demand(rate.bitrate == null || rate.bitrate in h.bitrates, "videoBitrate", "超出设备码率范围 ${h.bitrates}", "调整码率")
    demand(quality?.crf == null, "crf", "设备编码器不接收软件 CRF", "选择软件", "清除 CRF 并设置硬件画质（CQ）")
    val q = quality?.let { it.hardwareQuality ?: (h.qualities.first + (h.qualities.last - h.qualities.first) / 2) }
    demand(q == null || q in h.qualities, "hardwareQuality", "硬件画质（CQ）超出 ${h.qualities}", "调整硬件画质（CQ）")
    val hevc = c.mime == "video/hevc"
    demand(a.tier == null || (hevc && a.tier in setOf("main", "high") && a.level != null),
        "tier", "指定 Tier 需要 HEVC 的明确 Level", "选择 HEVC 并指定 Level")
    val profile = profileCode(a.profile, hevc)
    val level = levelCode(a.level, hevc, a.tier)
    demand(level == null || profile != null, "profile", "指定 Level 需同时选择 Profile", "选择 Profile")
    demand(profile == null || h.profiles.any { (p, l) -> p == profile && (level == null || supportsLevel(l, level, hevc)) },
        "profile", "该组件未报告所选 Profile/Level", "选择设备支持的编码规格和级别")
    demand(a.bFrames == null || (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && a.bFrames in 0..16),
        "bFrames", "设备系统无法配置所选 B 帧数量", "将 B 帧数量恢复为自动")
    return HardwareFormat(mode, fps, a.gop?.let { (it / fps).toFloat() } ?: 2f, q, profile, level, a.bFrames)
}

private fun profileCode(name: String?, hevc: Boolean): Int? {
    if (name == null) return null
    val map = if (hevc) mapOf("main" to P.HEVCProfileMain, "main10" to P.HEVCProfileMain10) else
        mapOf("baseline" to P.AVCProfileBaseline, "main" to P.AVCProfileMain, "high" to P.AVCProfileHigh)
    return map[name] ?: throw InvalidChoice(Resolution.Conflict("profile", "不支持的 Profile $name", map.keys.toList()))
}

private fun levelCode(level: String?, hevc: Boolean, tier: String?): Int? {
    if (level == null) return null
    val levels = if (hevc) listOf("1","2","2.1","3","3.1","4","4.1","5","5.1","5.2","6","6.1","6.2")
        else listOf("1","1b","1.1","1.2","1.3","2","2.1","2.2","3","3.1","3.2","4","4.1","4.2","5","5.1","5.2","6","6.1","6.2")
    val i = levels.indexOf(level)
    demand(i >= 0, "level", "编码器没有该 Level $level", "调整 Level")
    return 1 shl if (hevc) 2 * i + (if (tier == "high") 1 else 0) else i
}

private fun supportsLevel(reported: Int, requested: Int, hevc: Boolean): Boolean {
    if (!hevc) return reported >= requested
    val highTierRequested = Integer.numberOfTrailingZeros(requested) % 2 == 1
    val highTierReported = Integer.numberOfTrailingZeros(reported) % 2 == 1
    return reported >= requested && (!highTierRequested || highTierReported)
}
