package top.xvii.zheguang.encoding.hardware

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.os.Build
import android.os.SystemClock
import java.io.File
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import top.xvii.zheguang.encoding.*
import top.xvii.zheguang.ffmpeg.CommandExecutionGate
import top.xvii.zheguang.ffmpeg.FFmpegManager

/** 用选定 MediaCodec 生成独立视频，再将用户选择的源音轨和字幕按同一区间封装。 */
class HardwareEncoder(private val manager: FFmpegManager) : EncodingBackend {
    override suspend fun encode(request: BackendRequest): BackendResult = withContext(Dispatchers.IO) {
        requireNotNull(request.plan.hardware)
        require(request.plan.color.bitDepth == 8 && request.plan.color.filters.isEmpty()) { "Surface 路径仅支持 8-bit SDR" }
        val video = File(request.scratch(), "video.mp4")
        val lease = checkNotNull(CommandExecutionGate.tryAcquire()) { "已有处理任务正在执行" }
        val job = currentCoroutineContext()
        val name = lease.use { encodeVideo(request, video, job) }
        manager.checked(muxArguments(request, video))
        BackendResult(request.output, name)
    }

    private fun encodeVideo(request: BackendRequest, video: File, job: CoroutineContext): String {
        val codec = MediaCodec.createByCodecName(request.plan.encoderName)
        return try {
            codec.configure(mediaFormat(request.plan), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            val target = codec.createInputSurface()
            try {
                codec.start()
                val pipeline = VideoSurfacePipeline(request.plan.width, request.plan.height)
                pipeline.use {
                    val surface = pipeline.open(target)
                    val sink = EncodedTrack(codec, video, job)
                    sink.use { decode(request, surface, pipeline, sink, job) }
                }
                codec.name
            } finally {
                target.release()
            }
        } finally {
            codec.release()
        }
    }

    private fun muxArguments(request: BackendRequest, video: File) = buildList {
        addAll(listOf("ffmpeg", "-n", "-i", video.absolutePath))
        request.interval?.let { addAll(listOf("-ss", seconds(it.startUs))) }
        addAll(listOf("-i", request.input.absolutePath, "-map", "0:v:0", "-c:v", "copy"))
        request.interval?.let { addAll(listOf("-t", seconds(it.endUs - it.startUs))) }
        addAll(trackOptions(request.plan.tracks, 1))
        addAll(muxOptions(request.plan.mux, request.output.absolutePath))
    }
}

private fun decode(request: BackendRequest, surface: android.view.Surface, pipeline: VideoSurfacePipeline,
    sink: EncodedTrack, job: CoroutineContext) {
    val source = MediaExtractor()
    try {
        source.setDataSource(request.input.absolutePath)
        val track = request.plan.videoStreamIndex
        require(track in 0 until source.trackCount) { "系统解封装器无法定位所选视频轨 $track" }
        val format = source.getTrackFormat(track)
        val mime = requireNotNull(format.getString(MediaFormat.KEY_MIME))
        require(mime.startsWith("video/")) { "系统解封装器的轨道索引与源探测不一致" }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) format.setInteger(MediaFormat.KEY_ALLOW_FRAME_DROP, 0)
        source.selectTrack(track)
        val start = request.interval?.startUs ?: 0L
        val end = request.interval?.endUs
        if (start > 0) source.seekTo(start, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
        val decoder = MediaCodec.createDecoderByType(mime)
        try {
            decoder.configure(format, surface, null, 0)
            decoder.start()
            val clock = FrameTimeline(start, end, request.plan.picture.frameRate)
            val duration = if (format.containsKey(MediaFormat.KEY_DURATION)) format.getLong(MediaFormat.KEY_DURATION) else null
            pump(decoder, source, pipeline, sink, clock, end ?: duration, job)
        } finally {
            decoder.release()
        }
    } finally {
        source.release()
    }
}

private fun pump(decoder: MediaCodec, source: MediaExtractor, pipeline: VideoSurfacePipeline, sink: EncodedTrack,
    clock: FrameTimeline, end: Long?, job: CoroutineContext) {
    val info = MediaCodec.BufferInfo()
    var inputDone = false
    var lastPts = -1L
    var hasTexture = false
    var lastActivity = SystemClock.elapsedRealtime()
    fun draw(pts: Long) {
        job.ensureActive()
        sink.drain(false)
        pipeline.render(pts)
    }
    while (true) {
        job.ensureActive()
        check(SystemClock.elapsedRealtime() - lastActivity < 30_000) { "解码器长时间未返回画面" }
        if (!inputDone) {
            val index = decoder.dequeueInputBuffer(1_000)
            if (index >= 0) {
                inputDone = queueSample(decoder, index, source)
                lastActivity = SystemClock.elapsedRealtime()
            }
        }
        val index = decoder.dequeueOutputBuffer(info, 5_000)
        if (index < 0) continue
        lastActivity = SystemClock.elapsedRealtime()
        val pts = info.presentationTimeUs
        val eos = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
        val atEnd = end != null && pts >= end
        val display = info.size > 0 && !atEnd
        val ticks = if (display) clock.accept(pts) else emptyList()
        if (hasTexture) ticks.takeWhile { it < pts - clock.startUs }.forEach(::draw)
        decoder.releaseOutputBuffer(index, display)
        if (display) {
            pipeline.acquire()
            val previousTexture = hasTexture
            hasTexture = true
            ticks.filter { !previousTexture || it >= pts - clock.startUs }.forEach(::draw)
            lastPts = pts
        }
        if (eos || atEnd) break
    }
    if (hasTexture) clock.finish(end ?: (lastPts + 1)).forEach(::draw)
    sink.finish()
}

private fun queueSample(decoder: MediaCodec, index: Int, source: MediaExtractor): Boolean {
    val buffer = requireNotNull(decoder.getInputBuffer(index))
    val size = source.readSampleData(buffer, 0)
    if (size < 0) {
        decoder.queueInputBuffer(index, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
    } else {
        decoder.queueInputBuffer(index, 0, size, source.sampleTime, 0)
        source.advance()
    }
    return size < 0
}

private class EncodedTrack(private val codec: MediaCodec, path: File, private val job: CoroutineContext) : AutoCloseable {
    private val muxer = MediaMuxer(path.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
    private val info = MediaCodec.BufferInfo()
    private var track = -1
    private var frames = 0L

    fun drain(waitForEos: Boolean) {
        var activity = SystemClock.elapsedRealtime()
        while (true) {
            job.ensureActive()
            val index = codec.dequeueOutputBuffer(info, if (waitForEos) 10_000 else 0)
            when {
                index == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                    if (!waitForEos) return
                    check(SystemClock.elapsedRealtime() - activity < 30_000) { "硬件编码器未返回 EOS" }
                }
                index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    check(track < 0) { "编码器重复变更输出格式" }
                    track = muxer.addTrack(codec.outputFormat)
                    muxer.start()
                }
                index >= 0 -> {
                    try {
                        if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                            check(track >= 0) { "编码器尚未返回输出格式" }
                            muxer.writeSampleData(track, requireNotNull(codec.getOutputBuffer(index)), info)
                            frames++
                        }
                    } finally {
                        codec.releaseOutputBuffer(index, false)
                    }
                    activity = SystemClock.elapsedRealtime()
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                }
            }
        }
    }

    fun finish() {
        codec.signalEndOfInputStream()
        drain(true)
        check(frames > 0) { "所选片段中没有可编码的画面" }
        muxer.stop()
    }

    override fun close() = muxer.release()
}
