package top.xvii.zheguang.encoding

/** 按本片轨道规则得出的非视频字节数，以及需要补充码率或调整规则的源流索引。 */
data class TrackBudget(val nonVideoBytes: Long?, val unknownAudio: List<Int>, val unknownSubtitles: List<Int>)

/** 将预设中的轨道序号绑定到 [source]。复制轨优先使用实测字节，其次以 bit/s 估算；
 * AAC 使用设置码率。[containerBytes] 是调用方显示给用户的封装预留，单位为字节。可在任意线程运行。
 */
fun estimateTrackBudget(settings: EncodingSettings, source: SourceInfo, containerBytes: Long): TrackBudget {
    val unknownAudio = mutableListOf<Int>()
    val unknownSubtitles = mutableListOf<Int>()
    val trackBytes = mutableListOf<Long?>()
    fun estimate(track: SourceTrack, rate: Long?): Long? {
        val duration = track.durationMs ?: source.durationMs ?: return null
        return rate?.let { estimatedOutputBytes(it, 0, duration) }
    }
    source.audioTracks.forEachIndexed { index, track ->
        val bytes = when (val rule = settings.audioOverrides[index] ?: settings.audio) {
            AudioRule.Remove -> return@forEachIndexed
            AudioRule.Copy -> track.sizeBytes ?: estimate(track, track.bitrate)
            is AudioRule.Aac -> estimate(track, rule.bitrate)
        }
        if (bytes == null) unknownAudio += track.index
        trackBytes += bytes
    }
    source.subtitleTracks.forEachIndexed { index, track ->
        if (settings.subtitleOverrides[index] ?: settings.subtitles) {
            val bytes = track.sizeBytes ?: estimate(track, track.bitrate)
            if (bytes == null) unknownSubtitles += track.index
            trackBytes += bytes
        }
    }
    val total = source.durationMs?.let { estimateNonVideoBytes(it, emptyList(), trackBytes, containerBytes) }
    return TrackBudget(total, unknownAudio, unknownSubtitles)
}
