package top.xvii.zheguang.ui.encoding

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import top.xvii.zheguang.encoding.*

/** 专业页继续编辑同一份设置。轨道覆盖按排序后的同类轨道序号保存。 */
@Composable
internal fun ProfessionalEncodingScreen(
    group: Int, s: EncodingSettings, encoderNames: List<Pair<String, Boolean>>, audio: List<String>,
    subtitles: List<String>, info: SourceInfo?, plan: ResolvedEncoding?, edit: (EncodingSettings) -> Unit
) {
    val software = s.backend !is BackendPreference.Hardware && encoderNames.any { !it.second }
    val hardware = s.backend !is BackendPreference.Software && encoderNames.any { it.second }
    val a = s.advanced
    fun advanced(next: AdvancedSettings) = edit(s.copy(advanced = next))
    val goal = s.goal
    val encoder = when (val b = s.backend) {
        BackendPreference.Auto -> "自动"
        is BackendPreference.Hardware -> b.name ?: "硬件"
        is BackendPreference.Software -> b.name ?: "软件"
    }
    if (group == 0) {
        Choice("指定编码器", encoder, listOf("自动" to { edit(s.copy(backend = BackendPreference.Auto)) }) +
            encoderNames.map { (name, hardware) -> name to {
                edit(s.copy(backend = if (hardware) BackendPreference.Hardware(name) else BackendPreference.Software(name)))
            } })
        if (goal is EncodingGoal.Quality) {
            if (software || goal.crf != null) ValueField("恒定画质（CRF）", goal.crf?.toString().orEmpty(), hint = "数值越低，画质越高。留空使用当前编码格式的默认值。", decimal = true, errorHint = "请输入 0–51 的数值，留空使用自动值。", valid = {
                it.isBlank() || it.toDoubleOrNull()?.let { n -> n in 0.0..51.0 } == true
            }) { edit(s.copy(goal = goal.copy(crf = it.toDoubleOrNull()))) }
            if (hardware || goal.hardwareQuality != null) IntField("硬件画质（CQ）", goal.hardwareQuality, 0) { edit(s.copy(goal = goal.copy(hardwareQuality = it))) }
        } else {
            if (software || a.twoPass) Toggle("两遍编码", a.twoPass) { advanced(a.copy(twoPass = it)) }
            if (hardware || a.hardwareRateControl != null) Choice("硬件码率控制", a.hardwareRateControl?.name ?: "自动", listOf("自动" to {
                advanced(a.copy(hardwareRateControl = null))
            }) + HardwareRateControl.values().map { mode -> mode.name to { advanced(a.copy(hardwareRateControl = mode)) } })
        }
        RateLimits(a) { peak, buffer -> advanced(a.copy(peakBitrate = peak, bufferBits = buffer)) }
        if (software || a.preset != null) StringField("速度预设（Preset）", a.preset) { advanced(a.copy(preset = it)) }
        if (software || a.tune != null) StringField("内容调优（Tune）", a.tune) { advanced(a.copy(tune = it)) }
        StringField("编码规格（Profile）", a.profile) { advanced(a.copy(profile = it)) }
        StringField("编码级别（Level）", a.level) { advanced(a.copy(level = it)) }
        if ((software && s.codec == VideoCodec.H265) || a.tier != null) StringField("码率等级（Tier）", a.tier) { advanced(a.copy(tier = it)) }
    }
    if (group == 1) {
        val fixed = s.size as? PictureSize.Fixed
        ValueField("输出分辨率（宽×高）", fixed?.let { "${it.width}x${it.height}" }.orEmpty(),
            "跟随源片", { it.isBlank() || parsePair(it, 'x') != null }, errorHint = "请输入宽×高，例如 1920×1080。留空跟随源片。",
            source = info?.displayWidth?.let { "$it×${info.displayHeight ?: "?"}" } ?: "—", effective = plan?.let { "${it.width}×${it.height}" } ?: "—") { value ->
            val size = parsePair(value, 'x')
            edit(s.copy(size = size?.let { PictureSize.Fixed(it.first, it.second) } ?: PictureSize.FollowSource))
        }
        val rate = s.frameRate as? FrameRate.Constant
        ValueField("帧率（分子/分母）", rate?.let { "${it.numerator}/${it.denominator}" }.orEmpty(),
            "跟随源片", { it.isBlank() || parsePair(it, '/') != null }, errorHint = "请输入分子/分母，例如 30000/1001。留空跟随源片。",
            source = readableRate(info?.averageFrameRate), effective = plan?.let { it.picture.frameRate?.let(::readableRate) ?: "源时间戳" } ?: "—") { value ->
            val pair = parsePair(value, '/')
            edit(s.copy(frameRate = pair?.let { FrameRate.Constant(it.first, it.second) } ?: FrameRate.FollowSource))
        }
        if (software || a.scaleAlgorithm != null) StringField("缩放算法", a.scaleAlgorithm) { advanced(a.copy(scaleAlgorithm = it)) }
        IntField("关键帧间隔（GOP，帧）", a.gop, 1) { advanced(a.copy(gop = it)) }
        if (software || a.sceneCut != null) IntField("场景切换阈值", a.sceneCut, 0) { advanced(a.copy(sceneCut = it)) }
        IntField("B 帧", a.bFrames, 0) { advanced(a.copy(bFrames = it)) }
        if (software || a.referenceFrames != null) IntField("参考帧", a.referenceFrames, 1) { advanced(a.copy(referenceFrames = it)) }
        if (software || a.aqMode != null) IntField("自适应量化（AQ）模式", a.aqMode, 0) { advanced(a.copy(aqMode = it)) }
        if (software || a.aqStrength != null) ValueField("自适应量化（AQ）强度", a.aqStrength?.toString().orEmpty(), decimal = true, errorHint = "请输入大于或等于 0 的数值，留空使用自动值。", valid = {
            it.isBlank() || it.toDoubleOrNull()?.let { n -> n.isFinite() && n >= 0 } == true
        }) { advanced(a.copy(aqStrength = it.toDoubleOrNull())) }
    }
    if (group == 2) {
        val color = s.color
        val modes = mapOf(HdrMode.FOLLOW_SOURCE to "跟随源片", HdrMode.KEEP_HDR to "保留 HDR", HdrMode.TO_SDR to "转为 SDR")
        Choice("HDR 处理", modes.getValue(color.hdr), modes.map { (mode, label) ->
            label to { edit(s.copy(color = color.copy(hdr = mode))) }
        }, source = info?.transfer ?: "—", effective = plan?.color?.transfer ?: "—")
        IntField("位深", color.bitDepth, 1, info?.bitDepth?.let { "$it bit" } ?: "—", plan?.color?.bitDepth?.let { "$it bit" } ?: "—") { edit(s.copy(color = color.copy(bitDepth = it))) }
        StringField("像素格式", color.pixelFormat, info?.pixelFormat ?: "—", plan?.color?.pixelFormat ?: "—") { edit(s.copy(color = color.copy(pixelFormat = it))) }
        StringField("色域", color.primaries, info?.primaries ?: "—", plan?.color?.primaries ?: "—") { edit(s.copy(color = color.copy(primaries = it))) }
        StringField("传递函数", color.transfer, info?.transfer ?: "—", plan?.color?.transfer ?: "—") { edit(s.copy(color = color.copy(transfer = it))) }
        StringField("色彩矩阵", color.matrix, info?.matrix ?: "—", plan?.color?.matrix ?: "—") { edit(s.copy(color = color.copy(matrix = it))) }
        StringField("色彩范围", color.range, info?.range ?: "—", plan?.color?.range ?: "—") { edit(s.copy(color = color.copy(range = it))) }
    }
    if (group == 3) {
        val aac = s.audio as? AudioRule.Aac
        if (aac != null) AacFields(aac) { edit(s.copy(audio = it)) }
        if (audio.isEmpty()) Text("没有可设置的音轨")
        audio.forEachIndexed { index, name ->
            val rule = s.audioOverrides[index]
            val inherited = "跟随统一设置（${audioLabel(s.audio)}）"
            Choice(name, rule?.let(::audioLabel) ?: inherited, listOf(inherited to {
                edit(s.copy(audioOverrides = s.audioOverrides - index))
            }) + audioRules.map { (label, next) ->
                label to { edit(s.copy(audioOverrides = s.audioOverrides + (index to next))) }
            })
            if (rule is AudioRule.Aac) AacFields(rule) { edit(s.copy(audioOverrides = s.audioOverrides + (index to it))) }
        }
        Toggle("默认保留字幕", s.subtitles) { edit(s.copy(subtitles = it)) }
        if (subtitles.isEmpty()) Text("没有可设置的字幕轨")
        subtitles.forEachIndexed { index, name ->
            val override = s.subtitleOverrides[index]
            val inherited = "跟随统一设置（${if (s.subtitles) "保留" else "不保留"}）"
            Choice(name, override?.let { if (it) "保留" else "不保留" } ?: inherited, listOf(
                inherited to { edit(s.copy(subtitleOverrides = s.subtitleOverrides - index)) },
                "保留" to { edit(s.copy(subtitleOverrides = s.subtitleOverrides + (index to true))) },
                "不保留" to { edit(s.copy(subtitleOverrides = s.subtitleOverrides + (index to false))) }
            ))
        }
        Choice("封装格式", s.container.name, OutputContainer.values().map { it.name to { edit(s.copy(container = it)) } })
        if (s.container == OutputContainer.MP4) Toggle("MP4 快速起播（Fast Start）", s.fastStart) { edit(s.copy(fastStart = it)) }
    }
}

private fun parsePair(text: String, separator: Char): Pair<Int, Int>? {
    val parts = text.replace('×', 'x').lowercase().split(separator)
    if (parts.size != 2) return null
    val x = parts[0].trim().toIntOrNull()?.takeIf { it > 0 } ?: return null
    val y = parts[1].trim().toIntOrNull()?.takeIf { it > 0 } ?: return null
    return x to y
}

@Composable private fun AacFields(aac: AudioRule.Aac, edit: (AudioRule.Aac) -> Unit) {
    ValueField("AAC 码率（bit/s）", aac.bitrate.toString(), integer = true, errorHint = "请输入大于 0 的整数。", valid = { (it.toLongOrNull() ?: 0) > 0 }) {
        edit(aac.copy(bitrate = it.toLong()))
    }
    IntField("采样率（Hz）", aac.sampleRate, 1) { edit(aac.copy(sampleRate = it)) }
    IntField("声道数", aac.channels, 1) { edit(aac.copy(channels = it)) }
}

@Composable private fun Toggle(label: String, checked: Boolean, change: (Boolean) -> Unit) {
    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f)); Switch(checked = checked, onCheckedChange = change)
    }
}

@Composable private fun StringField(label: String, value: String?, source: String? = null, effective: String? = null, edit: (String?) -> Unit) {
    ValueField(label, value.orEmpty(), source = source, effective = effective, hint = when {
        "Preset" in label -> "控制编码速度与压缩效率，例如 medium。"
        "Tune" in label -> "按素材特点调整编码策略。可用值取决于编码器。"
        "Profile" in label -> "限制可用编码工具，以匹配播放设备。"
        "Level" in label -> "限制解码所需的分辨率、帧率和码率。"
        "Tier" in label -> "设置 HEVC 在当前级别下的码率上限。"
        else -> ""
    }) { edit(it.ifBlank { null }) }
}

@Composable private fun RateLimits(a: AdvancedSettings, apply: (Long?, Long?) -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    val label = listOfNotNull(a.peakBitrate?.let { "${displayUnits(it, 6)} Mb/s" },
        a.bufferBits?.let { "${displayUnits(it, 6)} Mbit" }).joinToString(" · ").ifBlank { "自动" }
    SettingRow("峰值码率与缓冲区", label) { open = true }
    if (open) {
        var peak by rememberSaveable { mutableStateOf(a.peakBitrate?.let { displayUnits(it, 6) }.orEmpty()) }
        var buffer by rememberSaveable { mutableStateOf(a.bufferBits?.let { displayUnits(it, 6) }.orEmpty()) }
        val p = parseUnits(peak.trim(), 6)
        val b = parseUnits(buffer.trim(), 6)
        val valid = (peak.isBlank() && buffer.isBlank()) || ((p ?: 0) > 0 && (b ?: 0) > 0)
        val keyboard = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Decimal)
        StudioDialog(onDismissRequest = { open = false }, title = { Text("峰值码率与缓冲区") },
            text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(peak, { peak = it }, label = { Text("峰值码率（Mb/s）") }, keyboardOptions = keyboard, singleLine = true)
                OutlinedTextField(buffer, { buffer = it }, label = { Text("VBV 缓冲区（Mbit）") }, keyboardOptions = keyboard, singleLine = true)
                Text(if (valid) "同时留空使用自动设置。" else if (p == null || p <= 0) "请填写大于 0 的峰值码率，或将两项留空。" else "请填写大于 0 的缓冲容量，或将两项留空。", style = MaterialTheme.typography.bodySmall)
            } }, dismissButton = { TextButton(onClick = { open = false }) { Text("取消") } },
            confirmButton = { Button(enabled = valid, onClick = { open = false; apply(p, b) }) { Text("应用") } })
    }
}

@Composable private fun IntField(label: String, value: Int?, min: Int, source: String? = null, effective: String? = null, edit: (Int?) -> Unit) {
    ValueField(label, value?.toString().orEmpty(), integer = true, source = source, effective = effective, errorHint = "请输入大于或等于 $min 的整数，留空使用自动值。", valid = { it.isBlank() || it.toIntOrNull()?.let { n -> n >= min } == true }) {
        edit(it.toIntOrNull())
    }
}
