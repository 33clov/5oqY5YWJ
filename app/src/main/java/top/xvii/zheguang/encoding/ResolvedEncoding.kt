package top.xvii.zheguang.encoding

import java.io.File

/** 已选视频编码器与封装的不可变快照。尺寸按显示方向，流索引使用 FFprobe 的绝对索引。 */
data class ResolvedEncoding(
    val encoderName: String, val mime: String, val videoStreamIndex: Int,
    val width: Int, val height: Int, val color: ResolvedColor,
    val rate: EncoderRate, val tracks: List<OutputTrack> = emptyList(),
    val picture: PictureOptions = PictureOptions(), val mux: MuxOptions = MuxOptions(),
    val hardware: HardwareFormat? = null
) {
    /** 整片码率预算，单位 bit/s；恒定质量模式下为空。 */
    val videoBitrate: Long? get() = rate.bitrate
}

/** 软件 CRF 或硬件质量值与整片平均、峰值和缓冲预算。 */
data class EncoderRate(val crf: Double? = null, val bitrate: Long? = null, val peak: Long? = null,
    val buffer: Long? = null, val twoPass: Boolean = false)

/** 编码器专用参数已在能力匹配时过滤，frameRate 为空时保留源时间戳。 */
data class PictureOptions(val frameRate: String? = null, val scale: String = "bicubic",
    val codecOptions: List<String> = emptyList(), val privateOptions: List<String> = emptyList())

/** 输出容器的 FFmpeg 名称及 MP4 索引位置。 */
data class MuxOptions(val format: String = "mp4", val fastStart: Boolean = true)

/** MediaCodec 所需参数，profile 与 level 为所选 MIME 对应的 Android 常量。 */
data class HardwareFormat(val mode: Int, val fps: Double, val gopSeconds: Float, val quality: Int? = null,
    val profile: Int? = null, val level: Int? = null, val bFrames: Int? = null)

/** 保存在任务快照中的色彩处理、帧格式及静态 HDR 编码参数。 */
data class ResolvedColor(val pixelFormat: String, val bitDepth: Int, val transfer: String? = null,
    val primaries: String? = null, val matrix: String? = null, val range: String? = null,
    val filters: List<String> = emptyList(), val hdrParams: List<String> = emptyList())

/** 指向输入流的轨道处理决定。 */
data class OutputTrack(val index: Int, val action: TrackAction)

/** 每条输出音频或字幕独立处理。 */
sealed class TrackAction {
    object CopyAudio : TrackAction()
    object CopySubtitle : TrackAction()
    data class Aac(val bitrate: Long, val sampleRate: Int? = null, val channels: Int? = null) : TrackAction()
}

/** 相对于源片起点的半开微秒区间。 */
data class EncodeInterval(val startUs: Long, val endUs: Long) {
    init { require(startUs >= 0 && endUs > startUs) }
}

/** 执行器接收可寻址本地源片、任务独占的临时目录以及待发布的新文件。 */
data class BackendRequest(val plan: ResolvedEncoding, val input: File, val output: File,
    val workDirectory: File, val interval: EncodeInterval? = null)

/** 成功编码并封装后的暂存结果，包含实际运行的编码器名称。 */
data class BackendResult(val file: File, val encoderName: String)

/** 软硬件共用接口。协程取消请求停止当前任务；调用方拥有暂存目录及发布操作。 */
fun interface EncodingBackend {
    /** 在 IO 线程执行 [request]，返回可探测的产物；失败抛出带原生原因的异常。 */
    suspend fun encode(request: BackendRequest): BackendResult
}
