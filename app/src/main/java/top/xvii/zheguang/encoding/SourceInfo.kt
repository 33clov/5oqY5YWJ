package top.xvii.zheguang.encoding

/** 单条源流的探测值。index 用于 FFmpeg 全局 -map，bitrate 单位为 bit/s。 */
data class SourceTrack(
    val index: Int,
    val type: String,
    val codec: String? = null,
    val language: String? = null,
    val bitrate: Long? = null,
    val channels: Int? = null,
    val sampleRate: Int? = null,
    val durationMs: Long? = null,
    val sizeBytes: Long? = null,
    val timeBase: String? = null,
    val startPts: Long? = null,
    val isDefault: Boolean = false,
    val isAttachedPicture: Boolean = false
)

/** 源片探测快照。主视频取默认视频流或第一条有效视频流；可缺失的量保留 null。
 * averageFrameRate 和 nominalFrameRate 是探测器报告的比值，不用于推断恒定帧率。
 * sideData 保留主视频流及采样帧上取得的元数据，包括 HDR 静态与动态条目。
 */
data class SourceInfo(
    val videoIndex: Int,
    val tracks: List<SourceTrack> = emptyList(),
    val formatName: String? = null,
    val sizeBytes: Long? = null,
    val durationMs: Long? = null,
    val width: Int? = null,
    val height: Int? = null,
    val displayWidth: Int? = null,
    val displayHeight: Int? = null,
    val rotation: Int? = null,
    val sampleAspectRatio: String? = null,
    val averageFrameRate: String? = null,
    val nominalFrameRate: String? = null,
    val variableFrameRate: Boolean? = null,
    val timeBase: String? = null,
    val startPts: Long? = null,
    val bitDepth: Int? = null,
    val pixelFormat: String? = null,
    val primaries: String? = null,
    val transfer: String? = null,
    val matrix: String? = null,
    val range: String? = null,
    val sideData: List<Map<String, String>> = emptyList()
) {
    /** 以源顺序返回音轨，保留全局索引。 */
    val audioTracks: List<SourceTrack> get() = tracks.filter { it.type == "audio" }
    /** 以源顺序返回字幕轨，保留全局索引。 */
    val subtitleTracks: List<SourceTrack> get() = tracks.filter { it.type == "subtitle" }
}
