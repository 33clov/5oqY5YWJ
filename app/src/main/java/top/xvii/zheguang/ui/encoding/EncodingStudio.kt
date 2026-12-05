package top.xvii.zheguang.ui.encoding

import androidx.compose.ui.res.stringResource
import top.xvii.zheguang.R

import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import java.util.Locale
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import top.xvii.zheguang.encoding.*

/** 用户入口。简化页和专业页收集同一个 Activity 作用域的状态。 */
@Composable
internal fun EncodingStudio(model: EncodingViewModel) {
    val state by model.state.collectAsState()
    val displayed = state.editing ?: state.settings
    val picker = rememberLauncherForActivityResult(PickEncodingVideos()) { model.importVideos(it) }
    var replacing by rememberSaveable { mutableStateOf<Uri?>(null) }
    val replacePicker = rememberLauncherForActivityResult(PickEncodingVideos(multiple = false)) { grants ->
        replacing?.let { model.importVideos(grants.take(1), replace = it) }
        replacing = null
    }
    val folder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri -> if (uri != null) model.folder(uri) }
    var playId by rememberSaveable { mutableStateOf<String?>(null) }
    var detailsId by rememberSaveable { mutableStateOf<String?>(null) }
    val play = state.history.find { it.id == playId }
    val logs = state.history.find { it.id == detailsId }
    val historyScroll = androidx.compose.foundation.lazy.rememberLazyListState()
    val rangeState = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
    var chooseRange by rememberSaveable { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(state.message) {
        state.message?.let { snackbar.showSnackbar(it); model.notify(null) }
    }

    var editVideo by rememberSaveable { mutableStateOf(false) }
    var presetMenu by remember { mutableStateOf(false) }
    var group by rememberSaveable { mutableIntStateOf(0) }
    var moreVideo by rememberSaveable { mutableStateOf(false) }
    var showGoal by rememberSaveable { mutableStateOf(false) }
    var showResults by rememberSaveable { mutableStateOf(false) }
    val openTracks: () -> Unit = { editVideo = false; group = 3; model.mode(true) }
    val info = state.source?.info
    val idle = state.ready && !state.busy && state.imports == 0 && state.editing == null && state.proposed == null
    val canFull = state.folder != null || Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
    val folderDisplay = state.folder?.lastPathSegment ?: if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
        "Movies / 折光" else "请选择保存文件夹"
    val goal = displayed.goal
    val goalLabel = when (goal) {
        is EncodingGoal.TargetSize -> String.format(Locale.ROOT, "目标大小 %.2f MB", goal.bytes / 1e6)
        is EncodingGoal.AverageBitrate -> "平均码率 ${java.math.BigDecimal.valueOf(goal.bitsPerSecond, 6).stripTrailingZeros().toPlainString()} Mbps"
        is EncodingGoal.Quality -> "恒定画质"
    }
    val mime = if (displayed.codec == VideoCodec.H264) "video/avc" else "video/hevc"
    val candidates = state.capabilities.filter { it.mime == mime && it.kind != EncoderKind.Unknown }
    val hardware = displayed.backend as? BackendPreference.Hardware
    val chosen = candidates.firstOrNull { it.name == state.resolved?.encoderName }
    val qualityRange = (chosen ?: candidates.firstOrNull {
        hardware != null && it.kind == EncoderKind.Hardware && (hardware.name == null || it.name == hardware.name)
    })?.hardware?.qualities

    val sourcePanel: @Composable (Boolean) -> Unit = { side ->
        SourcePanel(state, { picker.launch(Unit) }, { replacing = state.source?.original; replacePicker.launch(Unit) }, model::select, model::removeSelected, side)
    }
    val sourceActions: @Composable () -> Unit = {
        if (state.imports > 0) Text("正在导入，还剩 ${state.imports} 个视频")
        if (state.capabilityError) TextButton(onClick = model::initialize) { Text("重新检测编码器") }
        else if (!state.ready) Text("正在检测可用编码器…")
    }
    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    val scrolled by remember { derivedStateOf { listState.firstVisibleItemIndex > 0 } }
    val compactBars = LocalConfiguration.current.screenWidthDp >= 640 && LocalDensity.current.fontScale < 1.35f
    Scaffold(snackbarHost = { SnackbarHost(snackbar) }, topBar = {
        Surface {
            val modes: @Composable () -> Unit = {
                StudioTabs(listOf("简化控制", "专业控制"), if (state.professional) 1 else 0) { model.mode(it == 1) }
            }
            Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.app_name), Modifier.weight(1f).padding(start = 8.dp), style = MaterialTheme.typography.titleLarge)
                    if (compactBars) modes()
                    Box {
                        TextButton(onClick = { presetMenu = true }) { Text("预设") }
                        DropdownMenu(presetMenu, { presetMenu = false }) {
                            listOf(true to "保存当前参数为预设", false to "应用已保存的预设").forEach { (save, label) ->
                                DropdownMenuItem(text = { Column {
                                    Text(label)
                                    if (save) Text("再次保存会覆盖已有预设", style = MaterialTheme.typography.bodySmall)
                                } }, enabled = state.editing == null && state.proposed == null, onClick = { presetMenu = false; model.preset(save) })
                            }
                        }
                    }
                }
                if (!compactBars) modes()
                if (state.professional && scrolled) {
                    val plan = state.resolved
                    val codec = if (displayed.codec == VideoCodec.H264) "H.264" else "H.265"
                    Text(listOfNotNull("输出  $codec", plan?.let { "${it.width}×${it.height}" },
                        plan?.rate?.crf?.let { "CRF $it" } ?: goalLabel,
                        if (state.conflict != null) "参数冲突" else null).joinToString(" · "),
                        Modifier.padding(horizontal = 8.dp, vertical = 4.dp), style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }, bottomBar = {
        Surface {
            val destination: @Composable () -> Unit = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { folder.launch(state.folder) }, modifier = Modifier.weight(1f)) {
                        Text("保存位置  $folderDisplay", maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    val latest = state.history.firstOrNull { it.phase in setOf(ExportPhase.ENCODING, ExportPhase.RESOLVING,
                        ExportPhase.VERIFYING, ExportPhase.PUBLISHING) } ?: state.history.firstOrNull()
                    if (latest != null) TextButton(onClick = { showResults = true }) {
                        val action = if (latest.range == null) "导出" else "预览"
                        val status = phaseLabel(latest.phase)
                        Text(if (latest.phase in listOf(ExportPhase.DONE, ExportPhase.FAILED)) "$action$status ›" else "$action · $status ›")
                    }
                    if (state.folder != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
                        TextButton(onClick = { model.folder(null) }) { Text("恢复默认目录") }
                }
            }
            val actions: @Composable () -> Unit = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { chooseRange = true }, enabled = idle && state.resolved != null,
                        shape = RoundedCornerShape(8.dp), modifier = Modifier.weight(0.85f)) { Text("预览效果") }
                    if (state.busy) Button(onClick = model::cancel, modifier = Modifier.weight(1.15f)) { Text(if (state.batchSize > 1) "取消这批任务" else "取消任务") }
                    else Button(onClick = { model.export(null) }, enabled = idle && canFull && state.resolved != null,
                        shape = RoundedCornerShape(8.dp), modifier = Modifier.weight(1.15f)) { Text("导出全片") }
                }
            }
            if (compactBars) Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { destination() }
                Box(Modifier.weight(1.25f)) { actions() }
            } else Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
                destination()
                actions()
            }
        }
    }) { padding ->
        BoxWithConstraints(Modifier.fillMaxSize().padding(padding)) {
            val wide = maxWidth >= 640.dp
            val short = wide && maxHeight < 360.dp && LocalDensity.current.fontScale < 1.35f
            val railWidth = (maxWidth * .24f).coerceIn(160.dp, 232.dp)
            val split = wide && state.professional && LocalDensity.current.fontScale < 1.35f
            Row(Modifier.fillMaxSize()) {
                if (split) Column(Modifier.width(railWidth)
                    .verticalScroll(rememberScrollState()).padding(start = 12.dp, top = 6.dp)) {
                    sourcePanel(true)
                    sourceActions()
                    TextButton(onClick = { showGoal = true }) { Text(goalLabel) }
                }
                LazyColumn(Modifier.weight(1f), state = listState, contentPadding = PaddingValues(horizontal = 16.dp, vertical = if (short) 4.dp else 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (!split) item { Column { sourcePanel(false); sourceActions() } }
                    item { Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (!state.professional) {
                            val pending = when {
                                state.imports > 0 -> "正在读取视频信息…"
                                state.source == null -> "选择视频后显示输出参数"
                                state.source?.error != null -> "请重新选择可读取的视频"
                                state.conflict != null -> "请先修改有冲突的参数"
                                state.capabilityError -> "请先重新检测编码器"
                                else -> "正在计算输出参数…"
                            }
                            OutputPanel(displayed, state.resolved, info, pending, { showGoal = true }) { editVideo = true }
                        } else {
                            if (!short) Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("编码参数", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                                TextButton(onClick = { showGoal = true }) { Text(goalLabel) }
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.weight(1f)) { StudioTabs(listOf("视频", "画面与帧结构", "色彩", "轨道与封装"), group) { group = it } }
                                if (short && !split) TextButton(onClick = { showGoal = true }) { Text(goalLabel) }
                            }
                            if (group in 0..2) {
                                if (LocalDensity.current.fontScale < 1.35f) CompareCells("参数", "源片", "设置", "生效值",
                                    Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), header = true)
                            }
                            if (group == 0) {
                                Panel {
                                    VideoFields(displayed, info, state.resolved, true, openTracks, model::edit)
                                    SettingRow("视频码率", when (goal) { is EncodingGoal.Quality -> "恒定画质"; is EncodingGoal.TargetSize -> "按目标大小"; is EncodingGoal.AverageBitrate -> "平均码率" },
                                        info?.tracks?.firstOrNull { it.index == info.videoIndex }?.bitrate?.let { String.format(Locale.ROOT, "%.2f Mb/s", it / 1e6) } ?: "—",
                                        state.resolved?.let { p -> p.videoBitrate?.let { String.format(Locale.ROOT, "%.3f Mb/s", it / 1e6) } ?: "随画面变化" } ?: "—") { showGoal = true }
                                }
                            }
                        }
                    } }
                    item { Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (state.professional && goal is EncodingGoal.AverageBitrate && info != null)
                            estimatedSizeSummary(info, displayed, state.resolved)?.let { Text(it) }
                        state.conflict?.let { issue ->
                            Surface(color = MaterialTheme.colorScheme.errorContainer, shape = RoundedCornerShape(8.dp)) {
                                Column(Modifier.padding(12.dp)) {
                                    val sourceError = state.source?.error != null
                                    Text(if (sourceError) "源片读取失败" else issue.lineSequence().first().substringAfter('：'), style = MaterialTheme.typography.titleMedium)
                                    val help = if (sourceError) issue else issue.lines().drop(1).joinToString("；")
                                    if (help.isNotBlank()) Text(help, style = MaterialTheme.typography.bodyMedium)
                                    if (sourceError) {
                                        TextButton(onClick = { replacing = state.source?.original; replacePicker.launch(Unit) }) { Text("重新选片") }
                                    } else if (state.conflictField == "twoPass" && displayed.backend is BackendPreference.Hardware && displayed.advanced.twoPass) {
                                        TextButton(onClick = { model.edit(displayed.copy(backend = BackendPreference.Software())) }) { Text("切换软件编码") }
                                        TextButton(onClick = { model.edit(displayed.copy(advanced = displayed.advanced.copy(twoPass = false))) }) { Text("关闭两遍编码") }
                                    } else {
                                        val field = state.conflictField
                                        val section = when (field) {
                                            "audio", "subtitles" -> 3
                                            "hdr", "primaries", "color", "bitDepth", "matrix", "transfer", "range" -> 2
                                            "size", "frameRate", "scaleAlgorithm", "gop", "bFrames", "referenceFrames", "sceneCut", "aqStrength", "aqMode" -> 1
                                            else -> 0
                                        }
                                        val goalConflict = field == "goal" || field == "videoBitrate"
                                        TextButton(onClick = {
                                            if (goalConflict) showGoal = true else {
                                                model.mode(true)
                                                group = section
                                                moreVideo = section == 0
                                            }
                                        }) { Text(when {
                                            goalConflict -> "修改编码目标"
                                            section == 3 -> "修改轨道设置"
                                            section == 2 -> "修改色彩参数"
                                            else -> "修改视频参数"
                                        }) }
                                    }
                                }
                            }
                        }
                        val a = displayed.advanced
                        if (group == 0 || !state.professional) SettingRow(if (state.professional) "高级视频参数" else "高级编码设置",
                            listOfNotNull(a.gop?.let { "GOP  $it 帧" }, displayed.color.bitDepth?.let { "$it-bit" })
                                .joinToString(" · ").ifBlank { if (a == AdvancedSettings() && displayed.color == ColorSettings() &&
                                    displayed.audioOverrides.isEmpty() && displayed.subtitleOverrides.isEmpty() && displayed.subtitles &&
                                    displayed.fastStart && displayed.container == OutputContainer.MP4) "默认" else "已自定义" }) {
                            if (state.professional) moreVideo = !moreVideo else { model.mode(true); group = if (a.gop != null) 1 else 0; moreVideo = true }
                        }
                        if (state.professional && (group != 0 || moreVideo)) Panel {
                            ProfessionalEncodingScreen(group, displayed, candidates.map { it.name to (it.kind == EncoderKind.Hardware) },
                                sourceAudioLabels(info), sourceSubtitleLabels(info), info, state.resolved, model::edit)
                        }
                        if (state.sources.size > 1) {
                            Text("全部视频使用当前参数。音轨和字幕按轨道顺序应用设置。", style = MaterialTheme.typography.bodySmall)
                            OutlinedButton(onClick = { model.export(null, all = true) },
                            enabled = idle && canFull) { Text("导出全部 ${state.sources.size} 个视频") }
                        }
                        if (state.history.isNotEmpty()) Section("任务记录")
                    } }
                    items(state.history, key = { it.id }) { record ->
                        if (record.phase == ExportPhase.DONE) TextButton(onClick = { detailsId = record.id }) {
                            Text(record.input.name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(if (record.range == null) "查看成片详情" else "查看预览详情")
                        } else ResultCard(record, !state.busy, { playId = record.id }, { detailsId = record.id }, { model.retry(record) })
                    }
                }
            }
        }
    }
    if (showResults && logs == null && play == null) StudioDialog(onDismissRequest = { showResults = false }, title = { Text("任务记录") },
        text = { LazyColumn(state = historyScroll, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(state.history, key = { it.id }) { record ->
                ResultCard(record, !state.busy, { playId = record.id },
                    { detailsId = record.id }, { showResults = false; model.retry(record) })
            }
        } }, confirmButton = { TextButton(onClick = { showResults = false }) { Text("关闭") } })
    if (editVideo) {
        val json = kotlinx.serialization.json.Json
        var data by rememberSaveable { mutableStateOf(json.encodeToString(EncodingSettings.serializer(), displayed)) }
        val draft = remember(data) { json.decodeFromString(EncodingSettings.serializer(), data) }
        StudioDialog(onDismissRequest = { editVideo = false }, title = { Text("输出规格") },
            text = { Column(Modifier.verticalScroll(rememberScrollState())) {
                VideoFields(draft, info, state.resolved.takeIf { draft == state.settings }, false,
                    { model.edit(draft); openTracks() }, { data = json.encodeToString(EncodingSettings.serializer(), it) },
                    tracksLabel = if (draft == displayed) "逐条设置音轨" else "应用并逐条设置音轨")
            } }, dismissButton = { TextButton(onClick = { editVideo = false }) { Text("取消") } },
            confirmButton = { Button(onClick = { editVideo = false; model.edit(draft) }) { Text("应用") } })
    }
    if (showGoal) GoalDialog(displayed, hardware != null || chosen?.kind == EncoderKind.Hardware, qualityRange,
        { showGoal = false }) { showGoal = false; model.edit(it) }
    if (chooseRange) rangeState.SaveableStateProvider(state.source?.original?.toString() ?: "source") {
        RangeDialog(state.source?.imported?.file, state.source?.info?.durationMs, goal is EncodingGoal.TargetSize, { chooseRange = false }) {
            chooseRange = false; model.export(it)
        }
    }
    state.proposedIssue?.let { issue ->
        val reason = issue.lineSequence().first().substringAfter('：').removeSuffix("。")
        val proposed = state.proposed
        val follow = proposed != null && proposed.color.hdr == HdrMode.KEEP_HDR &&
            issue.startsWith("HDR 处理：") && info?.transfer !in setOf("smpte2084", "arib-std-b67")
        AlertDialog(onDismissRequest = { model.confirmEdit(false) },
            title = { Text(if (follow) "这段源片无法保留 HDR" else reason) },
            text = { Text(if (follow) "源片没有 PQ 或 HLG 标记，可跟随源片的色彩设置。"
                else issue.lines().drop(1).joinToString("；").ifBlank { "还原本次修改，或保留设置后继续调整。" }) },
            confirmButton = { Button(onClick = {
                model.confirmEdit(false)
                if (follow && proposed != null) model.edit(proposed.copy(color = proposed.color.copy(hdr = HdrMode.FOLLOW_SOURCE)))
            }) { Text(if (follow) "跟随源片" else "还原设置") } },
            dismissButton = { TextButton(onClick = { model.confirmEdit(true) }) { Text("保留，稍后调整") } })
    }
    play?.let { item -> item.uri?.let { uri ->
        EncodingPlayback(Uri.parse(uri), item.input.playbackUri,
            item.range?.startMs ?: 0, item.range?.durationMs) { playId = null }
    } }
    if (play == null) logs?.let { record -> TaskDetails(record, { detailsId = null }, { playId = record.id }) }
}

@Composable
private fun ResultCard(record: StudioExport, idle: Boolean, play: () -> Unit, logs: () -> Unit, retry: () -> Unit) {
    val published = record.uri?.takeIf { record.range == null && record.phase == ExportPhase.DONE }
    if (published != null) {
        CompletedExport(record, Uri.parse(published), play, logs)
        return
    }
    val phase = phaseLabel(record.phase)
    OutlinedCard(Modifier.widthIn(max = 680.dp).fillMaxWidth()) {
        Column(Modifier.padding(12.dp)) {
            Text(record.input.name, style = MaterialTheme.typography.titleMedium)
            val action = if (record.range != null) "预览" else "导出"
            Text("$action · $phase", style = MaterialTheme.typography.labelLarge)
            if (record.range != null && record.phase == ExportPhase.DONE) Text("预览片段仅在本次使用期间保留。", style = MaterialTheme.typography.bodySmall)
            if (record.phase == ExportPhase.ENCODING) {
                val duration = record.range?.durationMs ?: record.input.info?.durationMs
                val position = record.encodedMs
                if (position != null && duration != null && duration > 0) {
                    LinearProgressIndicator(progress = { (position.toFloat() / duration).coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth())
                    Text("已编码 ${position / 1000.0} / ${duration / 1000.0} 秒", style = MaterialTheme.typography.bodySmall)
                } else LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            record.plan?.let { Text(planDescription(it), style = MaterialTheme.typography.bodySmall) }
            if (record.phase != ExportPhase.CANCELLED && record.message.isNotBlank()) Text(record.message)
            Row {
                if (record.uri != null) TextButton(onClick = play) { Text(if (record.range != null) "播放预览" else "播放成片") }
                TextButton(onClick = logs) { Text("详情与日志") }
                if (record.phase == ExportPhase.FAILED || record.phase == ExportPhase.CANCELLED)
                    TextButton(onClick = retry, enabled = idle) { Text("按原参数重试") }
            }
        }
    }
}

internal fun planDescription(plan: ResolvedEncoding) = listOfNotNull(plan.encoderName, "${plan.width} × ${plan.height}",
    plan.rate.bitrate?.let { String.format(Locale.ROOT, "%.3f Mbps", it / 1e6) } ?: plan.rate.crf?.let { "CRF $it" }, plan.color.pixelFormat,
    plan.hardware?.quality?.let { "CQ $it" }, plan.color.transfer, plan.picture.frameRate, plan.mux.format.uppercase()).joinToString(" · ")

internal fun phaseLabel(phase: ExportPhase) = when (phase) {
        ExportPhase.QUEUED -> "排队中"
        ExportPhase.RESOLVING -> "读取视频信息"
        ExportPhase.ENCODING -> "编码中"
        ExportPhase.VERIFYING -> "检查成片"
        ExportPhase.PUBLISHING -> "保存中"
        ExportPhase.DONE -> "完成"
        ExportPhase.FAILED -> "失败"
        ExportPhase.CANCELLED -> "已取消"
    }
