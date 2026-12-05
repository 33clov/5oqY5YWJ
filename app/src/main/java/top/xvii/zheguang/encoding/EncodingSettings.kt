package top.xvii.zheguang.encoding

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** 两套界面共享的输出意图。纯值对象可以在任意线程读取，码率单位为 bit/s。 */
@Serializable
data class EncodingSettings(
    val goal: EncodingGoal = EncodingGoal.Quality(),
    val codec: VideoCodec = VideoCodec.H264,
    val backend: BackendPreference = BackendPreference.Auto,
    val size: PictureSize = PictureSize.FollowSource,
    val frameRate: FrameRate = FrameRate.FollowSource,
    val color: ColorSettings = ColorSettings(),
    val audio: AudioRule = AudioRule.Copy,
    val audioOverrides: Map<Int, AudioRule> = emptyMap(),
    val subtitles: Boolean = true,
    val subtitleOverrides: Map<Int, Boolean> = emptyMap(),
    val container: OutputContainer = OutputContainer.MP4,
    val fastStart: Boolean = true,
    val advanced: AdvancedSettings = AdvancedSettings()
) {
    /** 当前画质模式的精确软件 CRF，其余模式返回 null。 */
    val crfOverride: Double? get() = (goal as? EncodingGoal.Quality)?.crf
}

/** 编码目标。每次只能选一种；体积以字节计，时长由实际任务提供。 */
@Serializable
sealed class EncodingGoal {
    /** 软件 CRF 与设备 CQ 分别保存；空值表示采用解析器的默认质量。 */
    @Serializable @SerialName("quality")
    data class Quality(val crf: Double? = null, val hardwareQuality: Int? = null) : EncodingGoal()

    /** 指定平均视频码率，单位 bit/s。 */
    @Serializable @SerialName("average")
    data class AverageBitrate(val bitsPerSecond: Long) : EncodingGoal()

    /** 指定包含全部轨道与封装的目标字节数。 */
    @Serializable @SerialName("size")
    data class TargetSize(val bytes: Long) : EncodingGoal()
}

/** 成片的视频压缩格式。 */
@Serializable enum class VideoCodec { H264, H265 }

/** 成片容器。 */
@Serializable enum class OutputContainer { MP4, MKV }

/** 后端偏好。手选后端时可再指定编码器的原始名称。 */
@Serializable
sealed class BackendPreference {
    /** 允许解析器匹配任一后端。 */
    @Serializable @SerialName("auto") data object Auto : BackendPreference()
    /** 设备编码器；name 是 MediaCodec 名称。 */
    @Serializable @SerialName("hardware") data class Hardware(val name: String? = null) : BackendPreference()
    /** 软件编码器；name 是 FFmpeg 编码器名称。 */
    @Serializable @SerialName("software") data class Software(val name: String? = null) : BackendPreference()
}

/** 按显示方向确定目标尺寸。 */
@Serializable
sealed class PictureSize {
    /** 每次套用都重新读取源显示尺寸。 */
    @Serializable @SerialName("source") data object FollowSource : PictureSize()
    /** 输出显示宽高，单位为像素。 */
    @Serializable @SerialName("fixed") data class Fixed(val width: Int, val height: Int) : PictureSize()
}

/** 保留源时间戳或指定精确有理数恒定帧率。 */
@Serializable
sealed class FrameRate {
    /** 使用源视频时间戳。 */
    @Serializable @SerialName("source") data object FollowSource : FrameRate()
    /** 每秒帧数的分子与分母。 */
    @Serializable @SerialName("constant") data class Constant(val numerator: Int, val denominator: Int = 1) : FrameRate()
}

/** 源色彩跟随、HDR 保留及色调映射意图。 */
@Serializable enum class HdrMode { FOLLOW_SOURCE, KEEP_HDR, TO_SDR }

/** 色彩覆盖为空时使用源片规则。 */
@Serializable
data class ColorSettings(
    val hdr: HdrMode = HdrMode.FOLLOW_SOURCE,
    val bitDepth: Int? = null,
    val pixelFormat: String? = null,
    val primaries: String? = null,
    val transfer: String? = null,
    val matrix: String? = null,
    val range: String? = null
)

/** 音轨规则。覆盖索引为同种轨道中的零起始顺序，套用时映射到当前源流索引。 */
@Serializable
sealed class AudioRule {
    /** 复制源轨道。 */
    @Serializable @SerialName("copy") data object Copy : AudioRule()
    /** 跳过该轨。 */
    @Serializable @SerialName("remove") data object Remove : AudioRule()
    /** AAC 编码；码率为 bit/s，采样率为 Hz，空值跟随源。 */
    @Serializable @SerialName("aac")
    data class Aac(val bitrate: Long = 128_000, val sampleRate: Int? = null, val channels: Int? = null) : AudioRule()
}

/** 请求设备支持的平均码率控制方式。 */
@Serializable enum class HardwareRateControl { VBR, CBR }

/** 专业参数。GOP 按帧，缓冲区按 bit；空值交给所选编码器解析。 */
@Serializable
data class AdvancedSettings(
    val peakBitrate: Long? = null,
    val bufferBits: Long? = null,
    val twoPass: Boolean = false,
    val preset: String? = null,
    val tune: String? = null,
    val profile: String? = null,
    val level: String? = null,
    val tier: String? = null,
    val gop: Int? = null,
    val sceneCut: Int? = null,
    val bFrames: Int? = null,
    val referenceFrames: Int? = null,
    val aqMode: Int? = null,
    val aqStrength: Double? = null,
    val scaleAlgorithm: String? = null,
    val hardwareRateControl: HardwareRateControl? = null
)
