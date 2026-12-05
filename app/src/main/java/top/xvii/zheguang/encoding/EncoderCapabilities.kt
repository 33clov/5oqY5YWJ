package top.xvii.zheguang.encoding

import top.xvii.zheguang.ffmpeg.FFmpegManager
import com.arthenica.ffmpegkit.ReturnCode

/** 硬件、软件和旧 Android 平台上身份无法确认的组件。 */
enum class EncoderKind { Hardware, Software, Unknown }

/** 来自平台目录的单个 MIME 的能力；尺寸与帧率组合通过实际 VideoCapabilities 联合验证。 */
data class EncoderCapability(
    val name: String, val mime: String, val kind: EncoderKind, val pixels: Set<String>,
    val filters: Set<String> = emptySet(), val hardware: ReportedHardware? = null
)

/** MediaCodec 上报格式与质量范围。validate 用于提交完整 MediaFormat 进行组合检查。 */
class ReportedHardware(val bitrates: LongRange, val modes: Set<Int>, val qualities: IntRange,
    val profiles: List<Pair<Int, Int>>, val colorFormats: Set<Int>,
    val validate: (ResolvedEncoding) -> Boolean)

internal fun encoderPixelFormats(name: String, help: String): Set<String> {
    val identity = Regex("^Encoder " + Regex.escape(name) + " \\[", RegexOption.MULTILINE)
    if (!identity.containsMatchIn(help)) return emptySet()
    val formats = help.lineSequence().map(String::trim).firstOrNull { it.startsWith("Supported pixel formats:") }
    return formats?.substringAfter(':')?.trim()?.split(Regex("\\s+"))?.filter(String::isNotEmpty)?.toSet().orEmpty()
}

internal fun filterAvailable(name: String, help: String): Boolean =
    help.lineSequence().any { it.trim() == "Filter $name" }

/** 从安装的 FFmpegKit 查询软件编码器、像素格式与滤镜。原生调用经 manager 切换到 IO。 */
suspend fun softwareCapabilities(manager: FFmpegManager): List<EncoderCapability> {
    suspend fun listing(vararg args: String): String {
        val session = manager.executeArguments(listOf("ffmpeg", "-hide_banner") + args)
        check(ReturnCode.isSuccess(session.returnCode)) { session.output.orEmpty() }
        return session.output.orEmpty()
    }
    // 定向查询避免设备原生异步日志队列截断长滤镜清单。
    val x86Package = System.getProperty("os.arch") in setOf("x86_64", "amd64")
    val conversions = if (x86Package) setOf("geq", "scale", "tonemap") else setOf("zscale", "tonemap")
    val filters = conversions.filter { name ->
        val help = listing("-h", "filter=$name")
        filterAvailable(name, help)
    }.toSet()
    return mapOf("libx264" to "video/avc", "libx265" to "video/hevc").mapNotNull { (name, mime) ->
        val pixels = encoderPixelFormats(name, listing("-h", "encoder=$name"))
        if (pixels.isEmpty()) null else EncoderCapability(name, mime, EncoderKind.Software, pixels, filters)
    }
}
