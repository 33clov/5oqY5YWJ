package top.xvii.zheguang.encoding

/** x86_64 随包 zimg 使用 AVX 指令。通过 FFmpeg 的浮点像素表达式实现 BT.2020 到 BT.709 的转换。 */
internal fun portableToneMap(transfer: String, range: String): List<String> {
    require(transfer in setOf("smpte2084", "arib-std-b67"))
    fun perChannel(expression: (String) -> String) = rgbFilter(listOf("r", "g", "b").map {
        expression("$it(X,Y)")
    })

    val linear = if (transfer == "smpte2084") listOf(perChannel { x ->
        // ST 2084 解码到线性光，以 100 cd/m² 为一个单位。
        "st(0,pow(max($x,0),1/78.84375));100*pow(max(ld(0)-0.8359375,0)/(18.8515625-18.6875*ld(0)),1/0.1593017578125)"
    }) else listOf(perChannel { x ->
        "if(lte($x,0.5),$x*$x/3,(exp(($x-0.55991073)/0.17883277)+0.28466892)/12)"
    }, perChannel { x ->
        // 使用与 zscale 默认路径一致的 HLG 1000 cd/m² 显示变换。
        "10*pow(max(0,$x),1.2)"
    })
    val primaries = rgbFilter(listOf(
        "1.660491*r(X,Y)-0.587641*g(X,Y)-0.072850*b(X,Y)",
        "-0.124550*r(X,Y)+1.132900*g(X,Y)-0.008349*b(X,Y)",
        "-0.018150*r(X,Y)-0.100579*g(X,Y)+1.118729*b(X,Y)"
    ))
    return listOf("scale=in_color_matrix=bt2020:in_range=$range:out_range=pc", "format=gbrpf32le") +
        linear + listOf(primaries, "setparams=color_trc=linear:color_primaries=bt709:colorspace=gbr",
        "tonemap=tonemap=mobius:desat=2", perChannel { "pow(max($it,0),1/2.4)" },
        "scale=out_color_matrix=bt709:in_range=pc:out_range=tv", "format=yuv420p")
}

private fun rgbFilter(expressions: List<String>) =
    "geq=" + listOf("r", "g", "b").zip(expressions).joinToString(":") { (channel, value) ->
        "$channel='$value'"
    } + ":interpolation=nearest"
