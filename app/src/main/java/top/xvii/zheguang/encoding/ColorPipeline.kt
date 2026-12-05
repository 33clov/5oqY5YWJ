package top.xvii.zheguang.encoding

import java.math.BigDecimal
import java.math.RoundingMode

internal fun masteringDisplay(fields: Map<String, String>): String? {
    fun units(key: String, scale: Int): Long? {
        val fraction = fields[key]?.split('/') ?: return null
        val numerator = fraction.first().toBigDecimalOrNull()
        val denominator = if (fraction.size == 1) BigDecimal.ONE else fraction.last().toBigDecimalOrNull()
        if (numerator == null || denominator == null || denominator.signum() <= 0 || numerator.signum() < 0) return null
        return numerator.multiply(scale.toBigDecimal()).divide(denominator, 0, RoundingMode.HALF_UP)
            .toPlainString().toLongOrNull()
    }
    val keys = listOf("green", "blue", "red", "white_point")
    val pairs = keys.map { key ->
        val x = units("${key}_x", 50000) ?: return null
        val y = units("${key}_y", 50000) ?: return null
        "($x,$y)"
    }
    val max = units("max_luminance", 10000) ?: return null
    val min = units("min_luminance", 10000) ?: return null
    return "G${pairs[0]}B${pairs[1]}R${pairs[2]}WP${pairs[3]}L($max,$min)"
}

internal fun toneMappedColor() = ResolvedColor(
    "yuv420p", 8, "bt709", "bt709", "bt709", "tv",
    filters = listOf("zscale=transfer=linear:npl=100", "format=gbrpf32le", "zscale=primaries=bt709",
        "tonemap=tonemap=mobius:desat=2", "zscale=transfer=bt709:matrix=bt709:range=limited", "format=yuv420p")
)
