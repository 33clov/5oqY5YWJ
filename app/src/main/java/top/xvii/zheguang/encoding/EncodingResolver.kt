package top.xvii.zheguang.encoding

/** 将不可变设置与整片源数据和候选能力匹配，可从任意线程调用。候选对象只查询已缓存的平台能力。 */
fun resolve(settings: EncodingSettings, source: SourceInfo, candidates: List<EncoderCapability>): Resolution {
    val mime = if (settings.codec == VideoCodec.H264) "video/avc" else "video/hevc"
    val choices = candidates.filter { it.mime == mime && matches(it, settings.backend) }
        .sortedBy { if (it.kind == EncoderKind.Hardware) 0 else 1 }
    val problems = mutableListOf<Resolution.Conflict>()
    for (choice in choices) {
        try {
            return Resolution.Ready(resolveCandidate(settings, source, choice))
        } catch (invalid: InvalidChoice) {
            problems += invalid.problem
        }
    }
    if (choices.isEmpty() && settings.backend is BackendPreference.Hardware && candidates.any {
        it.mime == mime && it.kind == EncoderKind.Unknown && (settings.backend.name == null || it.name == settings.backend.name)
    }) return Resolution.Conflict("backend", "系统无法确认所选编码器是否使用硬件加速", listOf("选择已验证的软件编码器"))
    return problems.lastOrNull() ?: Resolution.Conflict("backend", "设备上没有符合当前编码方式和视频格式的编码器",
        listOf("将编码方式设为“自动”", "调整输出格式"))
}

private fun matches(c: EncoderCapability, pref: BackendPreference): Boolean = when (pref) {
    BackendPreference.Auto -> c.kind != EncoderKind.Unknown
    is BackendPreference.Software -> c.kind == EncoderKind.Software && (pref.name == null || c.name == pref.name)
    is BackendPreference.Hardware -> c.kind == EncoderKind.Hardware && (pref.name == null || c.name == pref.name)
}

private fun resolveCandidate(s: EncodingSettings, src: SourceInfo, c: EncoderCapability): ResolvedEncoding {
    val softwareName = if (s.codec == VideoCodec.H264) "libx264" else "libx265"
    val providerExists = if (c.kind == EncoderKind.Software) c.name == softwareName && c.hardware == null else c.hardware != null
    demand(providerExists, "backend", "应用无法调用所选编码器", "将编码方式设为“自动”，或选择其他编码器")
    val fixed = s.size as? PictureSize.Fixed
    val width = fixed?.width ?: src.displayWidth
    val height = fixed?.height ?: src.displayHeight
    demand(width != null && height != null && width > 0 && height > 0,
        "size", "无法确定输出宽度或高度", "请指定输出分辨率")
    val frameRate = s.frameRate as? FrameRate.Constant
    if (frameRate != null) demand(frameRate.numerator > 0 && frameRate.denominator > 0 &&
        frameRate.numerator.toDouble() / frameRate.denominator in 0.001..1000.0, "frameRate", "帧率超出范围", "调整帧率")
    val fps = frameRate?.let { "${it.numerator}/${it.denominator}" }
    val tracks = resolveTracks(s, src)
    val rate = rate(s, src, c)
    if (s.color.hdr == HdrMode.TO_SDR && src.sideData.any {
        it["side_data_type"].orEmpty().contains("DOVI", true) || it["side_data_type"].orEmpty().contains("Dolby Vision", true)
    }) {
        demand(src.sideData.any { it["dv_bl_signal_compatibility_id"] in setOf("1", "4", "6") }, "hdr",
            "未识别到可单独转换的 Dolby Vision 兼容基础层", "使用 HDR10 或 HLG 基础层素材")
    }
    val color = resolveColor(c, s.color, sourceColors(src))
    val w = requireNotNull(width)
    val h = requireNotNull(height)
    val aligned = when {
        color.pixelFormat.startsWith("yuv420") -> w % 2 == 0 && h % 2 == 0
        color.pixelFormat.startsWith("yuv422") -> w % 2 == 0
        else -> true
    }
    demand(aligned, "size", "尺寸与目标色度抽样不兼容", "使用偶数尺寸")
    val hevc = s.codec == VideoCodec.H265
    val p = s.advanced.profile
    demand(color.bitDepth <= 8 || p == null || p in setOf("main10", "high10"), "profile",
        "该 Profile 不能表示 10-bit 输出", "更改 Profile")
    demand(p != "baseline" || (s.advanced.bFrames ?: 0) == 0, "bFrames", "Baseline Profile 不允许 B 帧", "调整 B 帧或 Profile")
    val picture = if (c.hardware == null) softwarePicture(s.advanced, hevc, fps, rate)
        else PictureOptions(fps, "bilinear")
    val hw = c.hardware?.let {
        val nominalFps = frameRate?.let { f -> f.numerator.toDouble() / f.denominator } ?: sourceFps(src)
        demand(nominalFps != null && nominalFps.isFinite() && nominalFps > 0, "frameRate",
            "硬件编码需要明确的帧率", "指定恒定帧率", "选择软件")
        deviceFormat(c, s, requireNotNull(nominalFps), rate)
    }
    val plan = ResolvedEncoding(c.name, c.mime, src.videoIndex, w, h,
        color, rate, tracks, picture, MuxOptions(if (s.container == OutputContainer.MP4) "mp4" else "matroska",
            s.fastStart && s.container == OutputContainer.MP4), hw)
    demand(supportedFormat(c, plan), "format", "设备未报告对这组分辨率、帧率和编码规格的支持",
        "调整尺寸和帧率", "选择软件")
    return plan
}

private fun rate(s: EncodingSettings, src: SourceInfo, c: EncoderCapability): EncoderRate {
    val goal = s.goal
    val average = when (goal) {
        is EncodingGoal.Quality -> null
        is EncodingGoal.AverageBitrate -> goal.bitsPerSecond
        is EncodingGoal.TargetSize -> budget(src, goal.bytes, s)
    }
    demand(average == null || average > 0, "goal", "平均码率必须为正数", "增加码率")
    val quality = goal as? EncodingGoal.Quality
    demand(!s.advanced.twoPass || average != null, "twoPass", "两遍编码需要使用平均码率或目标大小", "更改目标", "关闭两遍编码")
    val crf = if (quality != null && c.hardware == null) {
        demand(quality.hardwareQuality == null, "hardwareQuality", "软件编码器无法应用硬件 CQ 数值", "改用硬件", "清空硬件画质（CQ）")
        (quality.crf ?: if (s.codec == VideoCodec.H264) 23.0 else 28.0).also {
            demand(it.isFinite() && it in 0.0..51.0, "crf", "CRF 必须在 0–51 范围内", "调整 CRF")
        }
    } else null
    return EncoderRate(crf, average, s.advanced.peakBitrate, s.advanced.bufferBits, s.advanced.twoPass)
}

private fun resolveTracks(s: EncodingSettings, src: SourceInfo): List<OutputTrack> = buildList {
    src.audioTracks.forEachIndexed { position, track ->
        when (val rule = s.audioOverrides[position] ?: s.audio) {
            AudioRule.Remove -> Unit
            AudioRule.Copy -> {
                demand(s.container != OutputContainer.MP4 || track.codec in setOf("aac","mp3","ac3","eac3","alac"),
                    "audio", "音轨 ${position + 1} 的编码格式（${track.codec ?: "未知"}）无法直接复制到 MP4", "转为 AAC、改用 MKV，或不保留此音轨")
                add(OutputTrack(track.index, TrackAction.CopyAudio))
            }
            is AudioRule.Aac -> {
                demand(rule.bitrate > 0, "audio", "音轨 ${position + 1} 的 AAC 码率须大于 0", "修改该音轨的 AAC 码率")
                demand(rule.sampleRate in setOf(null,7350,8000,11025,12000,16000,
                    22050,24000,32000,44100,48000,64000,88200,96000), "audio", "音轨 ${position + 1} 的采样率不受 AAC 支持", "使用 44100 或 48000 Hz，或清空采样率")
                demand(rule.channels == null || rule.channels in 1..8, "audio", "音轨 ${position + 1} 的声道数须为 1–8", "修改该音轨的声道数")
                add(OutputTrack(track.index, TrackAction.Aac(rule.bitrate, rule.sampleRate, rule.channels)))
            }
        }
    }
    src.subtitleTracks.forEachIndexed { position, track ->
        if (s.subtitleOverrides[position] ?: s.subtitles) {
            val allowed = if (s.container == OutputContainer.MP4) setOf("mov_text") else
                setOf("subrip","ass","ssa","webvtt","hdmv_pgs_subtitle","dvd_subtitle","dvb_subtitle")
            demand(track.codec in allowed, "subtitles", "字幕 ${position + 1}（${track.codec ?: "未知"}）无法直接复制到 ${s.container.name}",
                "更换封装格式，或不保留此字幕")
            add(OutputTrack(track.index, TrackAction.CopySubtitle))
        }
    }
}

private fun budget(source: SourceInfo, target: Long, settings: EncodingSettings): Long {
    // 为封装预留目标体积的 1%，使用整片时长和本次实际选中的轨道预算。
    val estimate = estimateTrackBudget(settings, source, target / 100)
    demand((source.durationMs ?: 0) > 0, "goal", "未读取到整片时长，无法计算目标大小", "重新选择视频，或使用平均码率")
    demand(estimate.unknownAudio.isEmpty(), "audio", "无法估算所保留音轨的大小", "将大小未知的音轨转为 AAC，或不保留该音轨")
    demand(estimate.unknownSubtitles.isEmpty(), "subtitles", "无法估算所保留字幕的大小", "不保留大小未知的字幕，或改用平均码率")
    val result = estimate.nonVideoBytes?.let { videoBudgetBps(target, it, source.durationMs ?: 0) }
    demand(result != null, "goal", "目标大小无法换算为有效的视频码率", if (estimate.nonVideoBytes != null && target <= estimate.nonVideoBytes) "音轨、字幕和封装已占满目标大小，请增大文件大小" else "请调整目标大小或使用平均码率")
    return requireNotNull(result)
}

private fun sourceFps(source: SourceInfo): Double? {
    val rate = source.averageFrameRate ?: source.nominalFrameRate ?: return null
    val parts = rate.split('/')
    val num = parts.first().toDoubleOrNull() ?: return null
    val den = if (parts.size == 1) 1.0 else parts.last().toDoubleOrNull() ?: return null
    return (num / den).takeIf { it.isFinite() && it > 0 }
}

private fun sourceColors(source: SourceInfo): SourceColorFacts {
    val dynamic = source.sideData.any { isDynamicHdr(it["side_data_type"]) }
    return SourceColorFacts(source.pixelFormat, source.bitDepth, source.primaries, source.transfer, source.matrix,
        source.range, dynamic, source.sideData.firstOrNull { it["side_data_type"] == "Mastering display metadata" },
        source.sideData.firstOrNull { it["side_data_type"] == "Content light level metadata" })
}

private fun supportedFormat(capability: EncoderCapability, plan: ResolvedEncoding): Boolean = try {
    capability.hardware?.validate?.invoke(plan) ?: true
} catch (error: IllegalArgumentException) {
    java.util.logging.Logger.getLogger("EncodingResolver").log(java.util.logging.Level.WARNING,
        "设备未接受 ${capability.name} 的这组参数", error)
    false
}
