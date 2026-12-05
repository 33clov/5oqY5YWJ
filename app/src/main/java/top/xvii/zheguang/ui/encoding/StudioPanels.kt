package top.xvii.zheguang.ui.encoding

import android.media.MediaMetadataRetriever
import android.os.Build
import android.util.Log
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import top.xvii.zheguang.encoding.*
import java.util.Locale

/** 将探测的帧率分数显示为带单位的小数，保留源数据精度。 */
internal fun readableRate(raw: String?): String {
    val parts = raw?.split('/') ?: return "—"
    val numerator = parts.firstOrNull()?.toDoubleOrNull() ?: return "—"
    val denominator = if (parts.size == 1) 1.0 else parts.getOrNull(1)?.toDoubleOrNull() ?: return "—"
    val rate = numerator / denominator
    return if (parts.size <= 2 && rate.isFinite() && rate > 0) String.format(Locale.ROOT, "%.2f fps", rate) else "—"
}

@Composable
internal fun Panel(content: @Composable ColumnScope.() -> Unit) {
    Surface(shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
        Column(Modifier.fillMaxWidth(), content = content)
    }
}

@Composable
internal fun StudioTabs(labels: List<String>, selected: Int, change: (Int) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()).selectableGroup()) {
        labels.forEachIndexed { index, label ->
            val active = index == selected
            Box(Modifier.selectable(active, role = Role.Tab) { change(index) }.heightIn(min = 48.dp),
                contentAlignment = Alignment.Center) {
                Text(label, Modifier.padding(horizontal = 13.dp, vertical = 12.dp),
                    color = if (active) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
                if (active) Box(Modifier.align(Alignment.BottomCenter).width(36.dp).height(2.dp)
                    .background(MaterialTheme.colorScheme.secondary))
            }
        }
    }
}

@Composable
internal fun SourcePanel(state: StudioState, pick: () -> Unit, replace: () -> Unit, select: (Int) -> Unit, remove: () -> Unit, side: Boolean = false) {
    val source = state.source
    var sourceMenu by remember { mutableStateOf(false) }
    var details by rememberSaveable(source?.original?.toString()) { mutableStateOf(false) }
    Panel {
        if (source == null) {
            SettingRow("源片", "选择视频", onClick = pick)
        } else {
            val info = source.info
            val file = source.imported?.file
            val thumbnail by produceState<android.graphics.Bitmap?>(null, file) {
                value = null
                if (file != null) value = withContext(Dispatchers.IO) {
                    val retriever = MediaMetadataRetriever()
                    try {
                        retriever.setDataSource(file.absolutePath)
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1)
                            retriever.getScaledFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 120, 160)
                        else retriever.getFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                    } catch (e: RuntimeException) {
                        Log.w("EncodingStudio", "源片缩略图读取失败", e)
                        null
                    } finally { retriever.release() }
                }
            }
            val content: @Composable (Modifier) -> Unit = { nameModifier ->
                thumbnail?.let { Image(it.asImageBitmap(), null, Modifier.size(43.dp, 64.dp)
                    .clip(RoundedCornerShape(4.dp)), contentScale = ContentScale.Crop) }
                Column(nameModifier.clickable(role = Role.Button) { details = !details }.heightIn(min = 48.dp)) {
                    Text(if (details) "源片 · 收起详情" else "源片 · 查看详情", style = MaterialTheme.typography.labelMedium)
                    if (details || side || '.' !in source.name) Text(source.name, fontWeight = FontWeight.SemiBold,
                        maxLines = if (details) Int.MAX_VALUE else if (side) 3 else 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                    else Row {
                        Text(source.name.substringBeforeLast('.'), Modifier.weight(1f, fill = false),
                            fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                        Text("." + source.name.substringAfterLast('.'), fontWeight = FontWeight.SemiBold, maxLines = 1)
                    }
                    val codec = info?.tracks?.firstOrNull { it.index == info.videoIndex }?.codec?.uppercase()
                    Text(listOfNotNull(codec, info?.displayWidth?.let { "$it×${info.displayHeight ?: "?"}" },
                        info?.averageFrameRate?.let(::readableRate), info?.durationMs?.let { String.format(Locale.ROOT, "%.3f s", it / 1000.0) })
                        .joinToString(" · ").ifBlank { source.error ?: "正在读取" }, style = MaterialTheme.typography.bodySmall)
                }
                Box {
                    TextButton(onClick = { sourceMenu = true }) { Text("选片") }
                    DropdownMenu(sourceMenu, { sourceMenu = false }) {
                        DropdownMenuItem(text = { Text("替换当前源片") }, onClick = { sourceMenu = false; replace() })
                        DropdownMenuItem(text = { Text("添加源片") }, onClick = { sourceMenu = false; pick() })
                    }
                }
            }
            if (side) Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                content(Modifier.fillMaxWidth())
            } else Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                content(Modifier.weight(1f))
            }
            if (state.sources.size > 1) Choice("当前源片", source.name, state.sources.mapIndexed { i, item -> item.name to { select(i) } })
            if (details) {
                Column(Modifier.padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    info?.let {
                        SourceFact("画面", listOfNotNull(it.displayWidth?.let { w -> "$w×${it.displayHeight ?: "?"}" },
                            readableRate(it.averageFrameRate), it.sizeBytes?.let(::fileSizeLabel)).joinToString(" · "))
                        SourceFact("音频与字幕", "${it.audioTracks.size} 条音轨 · ${it.subtitleTracks.size} 条字幕轨")
                        SourceFact("色彩", listOfNotNull(it.bitDepth?.let { d -> "$d bit" }, it.primaries, it.transfer).joinToString(" · ").ifBlank { "未知" })
                    }
                    var tech by remember { mutableStateOf(false) }
                    TextButton(onClick = { tech = !tech }) { Text(if (tech) "收起技术信息" else "技术信息") }
                    if (tech) Text(sourceDescription(source), style = MaterialTheme.typography.bodySmall)
                }
                TextButton(onClick = remove) { Text("移出当前列表") }
            }
        }
    }
}

@Composable
internal fun OutputPanel(settings: EncodingSettings, plan: ResolvedEncoding?, info: SourceInfo?, pending: String, editGoal: () -> Unit, toggle: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text("编码目标", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
        TextButton(onClick = toggle) { Text("输出规格") }
    }
    Panel {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val goal = settings.goal
            val metric = when (goal) {
                is EncodingGoal.TargetSize -> "目标大小" to fileSizeLabel(goal.bytes)
                is EncodingGoal.AverageBitrate -> "目标视频码率" to "${displayUnits(goal.bitsPerSecond, 6)} Mb/s"
                is EncodingGoal.Quality -> "恒定画质" to (plan?.rate?.crf?.let { "CRF $it" }
                    ?: plan?.hardware?.quality?.let { "CQ $it" } ?: "自动")
            }
            MetricPair("源片大小", info?.sizeBytes?.let(::fileSizeLabel) ?: "—", metric.first, metric.second, editGoal)
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            if (plan != null) {
                val sourceSize = info?.displayWidth?.let { w -> info.displayHeight?.let { h -> "${w}×$h" } }
                val outputSize = "${plan.width}×${plan.height}"
                val codec = if (settings.codec == VideoCodec.H264) "H.264" else "H.265"
                Text(listOfNotNull(if (sourceSize != null && sourceSize != outputSize) "$sourceSize → $outputSize" else outputSize,
                    codec, settings.container.name).joinToString(" · "), style = MaterialTheme.typography.titleSmall)
                if (goal is EncodingGoal.AverageBitrate && info != null) estimatedSizeSummary(info, settings, plan)?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall)
                }
            } else Text(pending, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

/** 以十进制 MB 展示体积，微小差值可读到字节。 */
internal fun fileSizeLabel(bytes: Long): String = if (bytes in 1..9999) "$bytes B"
    else String.format(Locale.ROOT, "%.2f MB", bytes / 1e6)

/** 并列呈现核对时需要一起读的两个指标。 */
@Composable
internal fun MetricPair(first: String, firstValue: String, second: String, secondValue: String, editGoal: () -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        listOf(first to firstValue, second to secondValue).forEachIndexed { i, (label, value) ->
            Column(Modifier.weight(1f).then(if (i == 1) Modifier.clickable(role = Role.Button, onClickLabel = "修改编码目标", onClick = editGoal).heightIn(min = 48.dp) else Modifier)) {
                Text(if (i == 1) "$label  ›" else label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(value, style = MaterialTheme.typography.titleLarge,
                    fontWeight = if (i == 1) FontWeight.SemiBold else FontWeight.Normal)
            }
        }
    }
}

@Composable
private fun SourceFact(label: String, value: String) {
    Column {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyMedium)
    }
}
