package top.xvii.zheguang.encoding

internal data class SourceColorFacts(val pixelFormat: String?, val depth: Int?, val primaries: String?,
    val transfer: String?, val matrix: String?, val range: String?, val dynamic: Boolean,
    val mastering: Map<String, String>?, val light: Map<String, String>?)

private val hdrTransfers = setOf("smpte2084", "arib-std-b67")
private val pixelDepths = listOf("yuv420p", "yuv422p", "yuv444p").flatMap { family ->
    listOf(family to 8, "${family}10le" to 10, "${family}12le" to 12)
}.toMap()
private val primariesNames = setOf("bt709", "bt2020", "bt470bg", "smpte170m")
private val matrixNames = setOf("bt709", "bt2020nc", "bt470bg", "smpte170m")
private val transferNames = setOf("bt709", "bt2020-10", "bt2020-12", "smpte170m", "iec61966-2-1") + hdrTransfers

internal fun resolveColor(c: EncoderCapability, opt: ColorSettings, src: SourceColorFacts): ResolvedColor {
    val hdr = src.transfer in hdrTransfers
    demand(!src.dynamic || opt.hdr == HdrMode.TO_SDR, "hdr",
        "当前编码方式无法确认成片是否保留动态 HDR 信息", "选择 HDR 转 SDR")
    demand(opt.hdr != HdrMode.KEEP_HDR || hdr, "hdr", "源片未标记为 PQ 或 HLG，无法保留 HDR。", "将 HDR 处理改为“跟随源片”，或选择带有 HDR 标记的视频。")
    if (opt.hdr == HdrMode.TO_SDR) {
        demand(hdr && src.primaries in primariesNames && src.matrix in matrixNames && src.range in setOf("tv", "pc"),
            "hdr", "转换为 SDR 需要完整的 HDR 色彩信息。", "请选择带有色域、色彩矩阵、范围和传递函数标记的 HDR 源片，或改为“跟随源片”。")
        val portable = "zscale" !in c.filters && c.filters.containsAll(setOf("geq", "scale", "tonemap")) &&
            src.primaries == "bt2020" && src.matrix == "bt2020nc"
        val mapped = if (portable) toneMappedColor().copy(
            filters = portableToneMap(requireNotNull(src.transfer), requireNotNull(src.range))
        ) else toneMappedColor()
        demand(listOf(opt.primaries to mapped.primaries, opt.transfer to mapped.transfer, opt.matrix to mapped.matrix,
            opt.range to mapped.range, opt.pixelFormat to mapped.pixelFormat).all { (ask, value) -> ask == null || ask == value } &&
            (opt.bitDepth == null || opt.bitDepth == mapped.bitDepth), "color", "转为 SDR 时，输出使用 BT.709、有限范围和 8 位色深",
            "清除与 BT.709 SDR 冲突的覆盖项")
        demand(c.hardware == null && (portable || c.filters.containsAll(setOf("zscale", "tonemap"))) && mapped.pixelFormat in c.pixels,
            "hdr", "当前编码器无法按所选设置将 HDR 转为 SDR", "选择支持该源色域色调映射的软件编码器")
        return mapped
    }
    val depth = opt.bitDepth ?: opt.pixelFormat?.let(pixelDepths::get) ?: src.depth ?: 8
    val family = when (src.pixelFormat?.take(7)) {
        "yuv422p", "yuvj422" -> "yuv422p"
        "yuv444p", "yuvj444" -> "yuv444p"
        else -> "yuv420p"
    }
    val pixel = opt.pixelFormat ?: if (depth == 8) family else "${family}${depth}le"
    demand(pixelDepths[pixel] == depth && pixel in c.pixels, "bitDepth", "当前编码设置无法输出 $pixel（$depth 位）",
        "选择支持该位深的软件编码器", "调整位深与像素格式")
    val pri = opt.primaries ?: src.primaries
    val trc = opt.transfer ?: src.transfer
    val matrix = opt.matrix ?: src.matrix
    val range = opt.range ?: src.range
    demand(opt.primaries == null || opt.primaries in primariesNames, "primaries", "未知目标色域", "跟随源片")
    demand(opt.transfer == null || opt.transfer in transferNames, "transfer", "未知目标传递函数", "跟随源片")
    demand(opt.matrix == null || opt.matrix in matrixNames, "matrix", "未知目标矩阵", "跟随源片")
    demand(range == null || range in setOf("tv", "pc"), "range", "未知色彩范围", "选择 tv 或 pc")
    val changed = pri != src.primaries || trc != src.transfer || matrix != src.matrix || range != src.range
    val params = if (hdr) hdrParameters(src, c, depth, changed) else emptyList()
    demand(hdr || trc !in hdrTransfers, "hdr", "SDR 输入无法直接标记为 HDR", "选择 SDR 传递函数")
    val filters = if (changed) {
        demand(c.hardware == null && "zscale" in c.filters && src.transfer in transferNames &&
            src.primaries in primariesNames && src.matrix in matrixNames && src.range in setOf("tv","pc"),
            "color", "色彩变换需要完整源标记和 zscale", "跟随源片")
        listOf("zscale=primaries=$pri:transfer=$trc:matrix=$matrix:range=" + if (range == "pc") "full" else "limited")
    } else emptyList()
    if (c.hardware != null) {
        demand(pri in setOf(null, "bt709") && matrix in setOf(null, "bt709") && trc in setOf(null,"bt709"),
            "color", "硬件编码暂未验证这组色彩参数", "选择软件编码器")
    }
    return ResolvedColor(pixel, depth, trc, pri, matrix, range, filters, params)
}

private fun hdrParameters(src: SourceColorFacts, c: EncoderCapability, depth: Int, changed: Boolean): List<String> {
    demand(src.depth != null && src.depth >= 10 && depth >= 10 && c.hardware == null && !changed &&
        src.primaries == "bt2020" && src.matrix == "bt2020nc", "hdr",
        "HDR 保留需要完整的 BT.2020 源标记及端到端 10-bit 处理", "选择支持 10-bit 的软件编码器", "选择 HDR 转 SDR")
    val params = mutableListOf<String>()
    src.mastering?.let {
        val value = masteringDisplay(it)
        demand(value != null, "hdr", "源片的母版显示信息（Mastering Display）不完整", "选择 HDR 转 SDR")
        params += "master-display=$value"
    }
    src.light?.let {
        val max = it["max_content"]?.toIntOrNull()
        val average = it["max_average"]?.toIntOrNull()
        demand(max != null && max in 0..65535 && average != null && average in 0..65535, "hdr",
            "源片的内容亮度信息（Content Light）不完整", "选择 HDR 转 SDR")
        params += "max-cll=$max,$average"
    }
    demand(params.isEmpty() || c.name == "libx265", "hdr", "静态 HDR 元数据需要 x265 写入", "选择 x265")
    return params
}
