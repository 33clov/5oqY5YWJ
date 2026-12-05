package top.xvii.zheguang.ui.encoding

import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import java.util.Locale
import top.xvii.zheguang.encoding.*

/** 先显示成片是否满足目标，再提供播放和文件操作。 */
@Composable
internal fun CompletedExport(record: StudioExport, uri: Uri, play: () -> Unit, details: () -> Unit) {
    val actual = record.outputBytes
    val target = (record.settings.goal as? EncodingGoal.TargetSize)?.bytes
    val source = record.input.info?.sizeBytes
    Column(Modifier.fillMaxWidth().padding(4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(record.input.name, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(actual?.let(::fileSizeLabel) ?: "导出完成", style = MaterialTheme.typography.headlineLarge)
        Text(when {
            target == null || actual == null -> "导出完成"
            actual <= target -> "已达到目标"
            else -> "超出目标 " + fileSizeLabel(actual - target)
        }, style = MaterialTheme.typography.titleMedium)
        val comparison = source?.takeIf { it > 0 && actual != null }?.let { original ->
            val percent = ((actual ?: original).toDouble() / original - 1) * 100
            when {
                percent == 0.0 -> "与源片一样大"
                percent > 0 -> String.format(Locale.ROOT, "比源片大 %.1f%%", percent)
                else -> String.format(Locale.ROOT, "比源片小 %.1f%%", -percent)
            }
        }
        val support = listOfNotNull(target?.let { "目标 ${fileSizeLabel(it)}" }, comparison).joinToString(" · ")
        if (support.isNotEmpty()) Text(support, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(4.dp))
        Button(onClick = play, modifier = Modifier.fillMaxWidth()) { Text("播放成片") }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            PublishedFolder(uri)
            TextButton(onClick = details) { Text("任务详情") }
        }
    }
}

/** 将任务结论与按需读取的参数和诊断日志分组。 */
@Composable
internal fun TaskDetails(record: StudioExport, close: () -> Unit, play: () -> Unit) {
    var params by rememberSaveable(record.id) { mutableStateOf(false) }
    var log by rememberSaveable(record.id) { mutableStateOf(false) }
    val clipboard = LocalClipboardManager.current
    val detail = record.details.ifBlank { "暂无执行日志" }
    StudioDialog(onDismissRequest = close, title = { Text(if (record.phase == ExportPhase.FAILED) "任务失败" else "任务详情") },
        text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(record.message.ifBlank { "${phaseLabel(record.phase)} · ${String.format(Locale.ROOT, "%.1f 秒", record.elapsedMs / 1000.0)}" },
                style = MaterialTheme.typography.titleMedium)
            Text(record.input.name, style = MaterialTheme.typography.bodyMedium)
            if (record.range == null && record.uri != null) {
                Text("输出文件", style = MaterialTheme.typography.labelSmall)
                PublishedName(Uri.parse(record.uri))
            }
            HorizontalDivider()
            TextButton(onClick = { params = !params }) { Text(if (params) "收起本次参数" else "查看本次参数") }
            if (params) SelectionContainer { Column {
                record.plan?.let { Text(planDescription(it)) }
                Text(kotlinx.serialization.json.Json.encodeToString(EncodingSettings.serializer(), record.settings),
                    style = MaterialTheme.typography.bodySmall)
            } }
            TextButton(onClick = { log = !log }) { Text(if (log) "收起执行日志" else "查看执行日志") }
            if (log) {
                TextButton(onClick = { clipboard.setText(AnnotatedString(detail)) }, enabled = record.details.isNotBlank()) { Text("复制日志") }
                SelectionContainer { Text(detail, style = MaterialTheme.typography.bodySmall) }
            }
        } }, dismissButton = { if (record.uri != null) TextButton(onClick = play) { Text(if (record.range == null) "播放成片" else "播放预览") } },
        confirmButton = { TextButton(onClick = close) { Text("关闭") } })
}
