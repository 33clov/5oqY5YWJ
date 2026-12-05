package top.xvii.zheguang.ui.encoding

import androidx.compose.material3.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import top.xvii.zheguang.encoding.*


/** 目标与数值在同一草稿内编辑，应用时一次提交。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun GoalDialog(s: EncodingSettings, hardware: Boolean, qualityRange: IntRange?, dismiss: () -> Unit, apply: (EncodingSettings) -> Unit) {
    val initial = s.goal
    val quality = initial as? EncodingGoal.Quality
    var mode by rememberSaveable { mutableIntStateOf(when (initial) {
        is EncodingGoal.Quality -> 0
        is EncodingGoal.TargetSize -> 1
        is EncodingGoal.AverageBitrate -> 2
    }) }
    var size by rememberSaveable { mutableStateOf((initial as? EncodingGoal.TargetSize)?.bytes?.let { displayUnits(it, 6) } ?: "100") }
    var rate by rememberSaveable { mutableStateOf((initial as? EncodingGoal.AverageBitrate)?.bitsPerSecond?.let { displayUnits(it, 6) } ?: "4") }
    var crf by rememberSaveable { mutableStateOf(quality?.crf) }
    var cq by rememberSaveable { mutableStateOf(quality?.hardwareQuality) }
    val stored = parseUnits(if (mode == 1) size else rate, 6)?.takeIf { it > 0 }
    StudioDialog(onDismissRequest = dismiss, title = { Text("编码目标") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("恒定画质", "目标大小", "平均码率").forEachIndexed { i, label ->
                    FilterChip(selected = i == mode, onClick = { mode = i }, label = { Text(label) })
                }
            }
            if (mode != 0) OutlinedTextField(if (mode == 1) size else rate, { if (mode == 1) size = it else rate = it },
                Modifier.fillMaxWidth(), label = { Text(if (mode == 1) "目标大小（MB）" else "平均码率（Mb/s）") },
                singleLine = true, isError = stored == null, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                supportingText = { Text(if (stored == null) "请输入大于 0 的数，最多六位小数" else if (mode == 1) "整片目标，包含音频与封装" else "输出视频轨的平均码率") })
            else if (hardware) {
                val options = qualityRange?.takeUnless { it.isEmpty() }?.let { listOf(it.first, ((it.first.toLong()+it.last)/2).toInt(), it.last).distinct() }.orEmpty()
                Choice("硬件画质", cq?.let { "CQ $it" } ?: "自动", listOf("自动" to { cq = null }) + options.map { q -> "CQ $q" to { cq = q } })
            } else {
                val options = listOf(18.0 to "高画质（CRF 18）", 23.0 to "标准（CRF 23）", 28.0 to "较小文件（CRF 28）")
                Choice("画质", options.firstOrNull { it.first == crf }?.second ?: crf?.let { "CRF $it" } ?: "自动",
                    listOf("自动" to { crf = null }) + options.map { (q, label) -> label to { crf = q } })
            }
        }
    }, dismissButton = { TextButton(onClick = dismiss) { Text("取消") } }, confirmButton = {
        Button(enabled = mode == 0 || stored != null, onClick = {
            val goal = when (mode) {
                0 -> EncodingGoal.Quality(crf, cq)
                1 -> stored?.let { EncodingGoal.TargetSize(it) }
                else -> stored?.let { EncodingGoal.AverageBitrate(it) }
            }
            if (goal != null) apply(s.copy(goal = goal))
        }) { Text("应用") }
    })
}

/** 简化和专业页共用的视频参数编辑器。 */
@Composable
internal fun VideoFields(s: EncodingSettings, info: SourceInfo?, resolved: ResolvedEncoding?, compare: Boolean, openTracks: () -> Unit, edit: (EncodingSettings) -> Unit, tracksLabel: String = "逐条设置音轨") {
    Choice("编码格式", if (s.codec == VideoCodec.H264) "H.264" else "H.265", listOf(
        "H.264" to { edit(s.copy(codec = VideoCodec.H264)) }, "H.265" to { edit(s.copy(codec = VideoCodec.H265)) }
    ), source = if (compare) info?.tracks?.firstOrNull { it.index == info.videoIndex }?.codec?.uppercase() ?: "—" else null, effective = resolved?.let { if (it.mime == "video/avc") "H.264" else "H.265" } ?: "—")
    val backend = when (val chosen = s.backend) {
        BackendPreference.Auto -> "自动"
        is BackendPreference.Software -> chosen.name ?: "软件"
        is BackendPreference.Hardware -> chosen.name ?: "硬件"
    }
    val strategy = when (s.backend) {
        BackendPreference.Auto -> "自动"
        is BackendPreference.Hardware -> "硬件"
        is BackendPreference.Software -> "软件"
    }
    val name = resolved?.encoderName ?: backend.takeIf { it != strategy }
    val backendLabel = listOfNotNull(strategy, name).joinToString(" · ")
    Choice("编码方式", if (compare) backend else backendLabel, listOf("自动" to { edit(s.copy(backend = BackendPreference.Auto)) },
        "硬件" to { edit(s.copy(backend = BackendPreference.Hardware())) },
        "软件" to { edit(s.copy(backend = BackendPreference.Software())) }), source = "—".takeIf { compare }, selectedOption = strategy, effective = resolved?.encoderName ?: "—")
    val fixed = s.size as? PictureSize.Fixed
    val sourceWidth = info?.displayWidth
    val sourceHeight = info?.displayHeight
    val options = mutableListOf("跟随源片" to { edit(s.copy(size = PictureSize.FollowSource)) })
    if (sourceWidth != null && sourceHeight != null && sourceWidth > 0 && sourceHeight > 0) {
        for (edge in listOf(1920, 1280, 854, 640, 320, 160)) {
            val longest = maxOf(sourceWidth, sourceHeight)
            if (edge < longest) {
                val w = (sourceWidth.toLong() * edge / longest / 2 * 2).toInt().coerceAtLeast(2)
                val h = (sourceHeight.toLong() * edge / longest / 2 * 2).toInt().coerceAtLeast(2)
                options.add("$w × $h" to { edit(s.copy(size = PictureSize.Fixed(w, h))) })
            }
        }
    }
    Choice("分辨率", fixed?.let { "${it.width} × ${it.height}" } ?: "跟随源片", options, source = if (compare) "${sourceWidth ?: "?"}×${sourceHeight ?: "?"}" else null,
        effective = resolved?.let { "${it.width}×${it.height}" } ?: "—")
    val fps = s.frameRate as? FrameRate.Constant
    Choice("帧率", fps?.let { "${it.numerator}/${it.denominator} fps" } ?: "跟随源片",
        listOf("跟随源片" to { edit(s.copy(frameRate = FrameRate.FollowSource)) }) +
            listOf(24, 25, 30, 60).map { "$it fps" to { edit(s.copy(frameRate = FrameRate.Constant(it))) } }, source = if (compare) readableRate(info?.averageFrameRate) else null,
        effective = resolved?.let { it.picture.frameRate?.let(::readableRate) ?: "源时间戳" } ?: "—")
    val audio = audioLabel(s.audio)
    val overrides = s.audioOverrides.size
    val label = if (overrides == 0) audio else "${overrides} 条音轨单独设置"
    val audioOptions = audioRules.map { (title, rule) -> title to { edit(s.copy(audio = rule)) } }
    val overrideActions = if (overrides == 0) emptyList() else listOf(
        tracksLabel to openTracks,
        "所有音轨改用统一设置" to { edit(s.copy(audioOverrides = emptyMap())) }
    )
    Choice("音频", label, audioOptions + overrideActions,
        source = if (compare) info?.audioTracks?.joinToString(" / ") { it.codec?.uppercase() ?: "未知" }?.ifEmpty { "—" } ?: "—" else null,
        selectedOption = if (s.audio is AudioRule.Aac) "转为 AAC" else audio,
        effective = resolved?.tracks?.filter { it.action != TrackAction.CopySubtitle }?.joinToString(" / ") { t ->
            if (t.action is TrackAction.Aac) "AAC" else info?.audioTracks?.find { it.index == t.index }?.codec?.uppercase() ?: "复制"
        }?.ifEmpty { "无音轨" } ?: "—")

}

internal val audioRules = listOf("直接复制" to AudioRule.Copy, "转为 AAC" to AudioRule.Aac(), "不保留" to AudioRule.Remove)
internal fun audioLabel(rule: AudioRule): String = when (rule) {
    AudioRule.Copy -> "直接复制"
    AudioRule.Remove -> "不保留"
    is AudioRule.Aac -> "转为 AAC · ${rule.bitrate / 1000} kbps"
}
