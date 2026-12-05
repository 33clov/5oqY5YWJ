package top.xvii.zheguang.encoding.hardware

import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import top.xvii.zheguang.encoding.EncoderCapability
import top.xvii.zheguang.encoding.EncoderKind
import top.xvii.zheguang.encoding.ReportedHardware
import top.xvii.zheguang.encoding.ResolvedEncoding

/** 枚举普通非加密视频编码组件。在 IO 上查询名称、Surface 支持及平台报告的组合能力。 */
suspend fun hardwareCapabilities(): List<EncoderCapability> = withContext(Dispatchers.IO) {
    MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filter { it.isEncoder }.flatMap { codec ->
        codec.supportedTypes.filter { it in setOf("video/avc", "video/hevc") }.mapNotNull { mime ->
            val caps = codec.getCapabilitiesForType(mime)
            val video = caps.videoCapabilities
            val encoder = caps.encoderCapabilities
            val colors = caps.colorFormats.toSet()
            if (MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface !in colors) return@mapNotNull null
            val qualities = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                encoder.qualityRange.lower..encoder.qualityRange.upper
            } else IntRange.EMPTY
            val modes = (0..2).filter(encoder::isBitrateModeSupported).filter {
                it != MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CQ || !qualities.isEmpty()
            }.toSet()
            val kind = when {
                Build.VERSION.SDK_INT < Build.VERSION_CODES.Q -> EncoderKind.Unknown
                codec.isHardwareAccelerated -> EncoderKind.Hardware
                else -> return@mapNotNull null
            }
            val reported = ReportedHardware(video.bitrateRange.lower.toLong()..video.bitrateRange.upper.toLong(),
                modes, qualities,
                caps.profileLevels.map { it.profile to it.level }, colors) { plan ->
                val fps = requireNotNull(plan.hardware).fps
                video.areSizeAndRateSupported(plan.width, plan.height, fps) && caps.isFormatSupported(mediaFormat(plan))
            }
            // EGL 颜色缓冲区为 RGBA8888。编码器报告的 Main10 不提高处理中间帧的精度。
            EncoderCapability(codec.name, mime, kind, setOf("yuv420p"), hardware = reported)
        }
    }
}

internal fun mediaFormat(plan: ResolvedEncoding): MediaFormat {
    val hw = requireNotNull(plan.hardware)
    return MediaFormat.createVideoFormat(plan.mime, plan.width, plan.height).apply {
        setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
        setFloat(MediaFormat.KEY_FRAME_RATE, hw.fps.toFloat())
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N_MR1) {
            setFloat(MediaFormat.KEY_I_FRAME_INTERVAL, hw.gopSeconds)
        } else {
            require(hw.gopSeconds == hw.gopSeconds.toInt().toFloat()) { "Android 7.0 只支持整秒关键帧间隔" }
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, hw.gopSeconds.toInt())
        }
        setInteger(MediaFormat.KEY_BITRATE_MODE, hw.mode)
        plan.videoBitrate?.let { setInteger(MediaFormat.KEY_BIT_RATE, Math.toIntExact(it)) }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) hw.quality?.let { setInteger(MediaFormat.KEY_QUALITY, it) }
        hw.profile?.let { setInteger(MediaFormat.KEY_PROFILE, it) }
        hw.level?.let { setInteger(MediaFormat.KEY_LEVEL, it) }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) hw.bFrames?.let { setInteger(MediaFormat.KEY_MAX_B_FRAMES, it) }
        if (plan.color.primaries == "bt709") setInteger(MediaFormat.KEY_COLOR_STANDARD, MediaFormat.COLOR_STANDARD_BT709)
        if (plan.color.transfer == "bt709") setInteger(MediaFormat.KEY_COLOR_TRANSFER, MediaFormat.COLOR_TRANSFER_SDR_VIDEO)
        when (plan.color.range) {
            "pc" -> setInteger(MediaFormat.KEY_COLOR_RANGE, MediaFormat.COLOR_RANGE_FULL)
            "tv" -> setInteger(MediaFormat.KEY_COLOR_RANGE, MediaFormat.COLOR_RANGE_LIMITED)
        }
    }
}
