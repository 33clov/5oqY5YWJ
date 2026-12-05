package top.xvii.zheguang.encoding

internal fun softwarePicture(a: AdvancedSettings, hevc: Boolean, fps: String?, rate: EncoderRate): PictureOptions {
    val generic = mutableListOf<String>()
    val encoderParams = mutableListOf<String>()
    fun option(key: String, value: Any?) { if (value != null) generic += listOf(key, value.toString()) }
    fun setting(key: String, value: Any?) { if (value != null) encoderParams += "$key=$value" }
    fun allowed(field: String, value: String?, choices: Set<String>) {
        demand(value == null || value in choices, field, "编码器不支持 $value", choices.joinToString("、"))
    }
    allowed("preset", a.preset, setOf("ultrafast", "superfast", "veryfast", "faster", "fast", "medium",
        "slow", "slower", "veryslow") + if (hevc) emptySet() else setOf("placebo"))
    allowed("tune", a.tune, if (hevc) setOf("psnr", "ssim", "grain", "zerolatency", "fastdecode", "animation")
        else setOf("film", "animation", "grain", "stillimage", "psnr", "ssim", "fastdecode", "zerolatency"))
    allowed("profile", a.profile, if (hevc) setOf("main", "main10", "mainstillpicture") else
        setOf("baseline", "main", "high", "high10"))
    val levels = if (hevc) setOf("1", "2", "2.1", "3", "3.1", "4", "4.1", "5", "5.1", "5.2", "6", "6.1", "6.2")
        else setOf("1", "1b", "1.1", "1.2", "1.3", "2", "2.1", "2.2", "3", "3.1", "3.2",
            "4", "4.1", "4.2", "5", "5.1", "5.2", "6", "6.1", "6.2")
    allowed("level", a.level, levels)
    allowed("tier", a.tier, if (hevc) setOf("main", "high") else emptySet())
    demand(a.tier != "high" || (a.level?.toDoubleOrNull() ?: 0.0) >= 4.0,
        "tier", "HEVC High Tier 需要 Level 4 或更高", "设置 Level 4 或更高", "使用 Main Tier")
    demand(a.hardwareRateControl == null, "hardwareRateControl", "软件编码器无法使用硬件码率控制", "清除硬件模式")
    demand(a.gop == null || a.gop > 0, "gop", "关键帧间隔必须大于零", "调整 GOP")
    demand(a.bFrames == null || a.bFrames in 0..16, "bFrames", "B 帧数量超出编码范围", "选择 0–16")
    demand(a.referenceFrames == null || a.referenceFrames in 1..16, "referenceFrames", "参考帧数量超出范围", "选择 1–16")
    demand(a.sceneCut == null || a.sceneCut in 0..100, "sceneCut", "场景切换阈值超出范围", "选择 0–100")
    demand(a.aqMode == null || a.aqMode in 0..(if (hevc) 4 else 3), "aqMode", "自适应量化（AQ）模式超出范围", "选择已支持的 自适应量化（AQ）模式")
    demand(a.aqStrength == null || a.aqStrength in 0.0..3.0, "aqStrength", "自适应量化（AQ）强度超出范围", "选择 0–3")
    demand((rate.peak == null) == (rate.buffer == null), "bufferBits", "峰值码率和 VBV 缓冲区需要一起设置", "同时设置两项")
    demand(rate.peak == null || (rate.peak >= (rate.bitrate ?: 1) && (rate.buffer ?: 0) > 0),
        "peakBitrate", "峰值码率须大于或等于平均码率，VBV 缓冲区须大于 0", "调整 VBV 参数")
    val algorithm = a.scaleAlgorithm ?: "bicubic"
    allowed("scaleAlgorithm", algorithm, setOf("neighbor", "bilinear", "bicubic", "area", "lanczos", "spline"))
    option("-preset", a.preset)
    option("-tune", a.tune)
    option("-profile:v", a.profile)
    if (hevc) setting("level-idc", a.level) else option("-level:v", a.level)
    setting("high-tier", a.tier?.let { if (it == "high") 1 else 0 })
    option("-g", a.gop)
    setting("scenecut", a.sceneCut)
    option("-bf", a.bFrames)
    option("-refs", a.referenceFrames)
    setting("aq-mode", a.aqMode)
    setting("aq-strength", a.aqStrength)
    return PictureOptions(fps, algorithm, generic, encoderParams)
}
