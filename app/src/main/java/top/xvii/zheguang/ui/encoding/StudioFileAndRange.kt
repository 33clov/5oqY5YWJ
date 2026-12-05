package top.xvii.zheguang.ui.encoding

import android.content.Intent
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.util.Log
import androidx.compose.foundation.background
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import kotlin.math.roundToLong
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import java.io.File
import java.math.BigDecimal
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import top.xvii.zheguang.encoding.PreviewRange

/** 以十进制单位显示已有整数值，保留可回写的精度。 */
internal fun displayUnits(value: Long, scale: Int): String =
    BigDecimal.valueOf(value, scale).stripTrailingZeros().toPlainString()

/** 将十进制输入精确还原为整数单位，拒绝负数、溢出和不可表示的精度。 */
internal fun parseUnits(text: String, scale: Int): Long? {
    if (text.length > 32 || !text.matches(Regex("(?:[0-9]+(?:\\.[0-9]*)?|\\.[0-9]+)"))) return null
    return try { BigDecimal(text).movePointRight(scale).longValueExact() }
    catch (_: ArithmeticException) { null }
}

/** 显示实际发布的文件，并在系统文件管理器中打开其目录。 */
@Composable
internal fun PublishedName(uri: Uri) {
    val context = LocalContext.current
    val resolver = context.contentResolver
    val name by produceState<String?>(null, uri) {
        value = withContext(Dispatchers.IO) {
            try {
                resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                    if (it.moveToFirst()) it.getString(0) else null
                }
            } catch (e: RuntimeException) { Log.w("EncodingStudio", "读取成片名称失败", e); null }
        }
    }
    Text(name ?: "已导出的文件", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
internal fun PublishedFolder(uri: Uri) {
    val context = LocalContext.current
    var error by remember(uri) { mutableStateOf<String?>(null) }
    val tree = DocumentsContract.isTreeUri(uri)
    val directory = if (tree) DocumentsContract.buildDocumentUriUsingTree(uri, DocumentsContract.getTreeDocumentId(uri))
        else DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:Movies/折光")
    TextButton(onClick = {
        val intent = Intent(Intent.ACTION_VIEW).setDataAndType(directory, DocumentsContract.Document.MIME_TYPE_DIR)
        if (tree) intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        try { context.startActivity(intent); error = null }
        catch (e: RuntimeException) {
            Log.w("EncodingStudio", "无法打开输出目录", e)
            error = if (tree) "系统无法打开所选输出文件夹。" else "请在系统文件中打开 Movies / 折光。"
        }
    }) { Text("打开所在文件夹") }
    error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
}

/** 以秒选择试压区间，并在后台读取所选起点的画面。 */
@Composable
internal fun RangeDialog(file: File?, duration: Long?, targetSize: Boolean, dismiss: () -> Unit, submit: (PreviewRange) -> Unit) {
    var start by rememberSaveable { mutableStateOf("0") }
    var length by rememberSaveable { mutableStateOf(displayUnits(minOf(duration ?: 3000L, 3000L), 3)) }
    val begin = parseUnits(start, 3)
    val size = parseUnits(length, 3)
    val limit = minOf(duration ?: Long.MAX_VALUE, Long.MAX_VALUE / 1000)
    val valid = begin != null && size != null && size > 0 && begin <= limit - size
    val position = begin?.takeIf { it < limit }
    val frame by produceState<android.graphics.Bitmap?>(null, file, position) {
        value = null
        if (file != null && position != null) {
            delay(160)
            value = withContext(Dispatchers.IO) {
                val reader = MediaMetadataRetriever()
                try {
                    reader.setDataSource(file.absolutePath)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1)
                        reader.getScaledFrameAtTime(position * 1000, MediaMetadataRetriever.OPTION_CLOSEST, 480, 270)
                    else reader.getFrameAtTime(position * 1000, MediaMetadataRetriever.OPTION_CLOSEST)
                } catch (e: RuntimeException) { Log.w("EncodingStudio", "读取起点画面失败", e); null }
                finally { reader.release() }
            }
        }
    }
    StudioDialog(onDismissRequest = dismiss, wide = true, title = { Text("选择预览片段") }, text = {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val wide = maxWidth >= 560.dp
            val preview: @Composable () -> Unit = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Box(Modifier.fillMaxWidth().height(if (wide) 96.dp else 128.dp)
                        .background(MaterialTheme.colorScheme.background), contentAlignment = androidx.compose.ui.Alignment.Center) {
                        frame?.let { Image(it.asImageBitmap(), "起点画面", Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
                            ?: Text("暂无画面预览", style = MaterialTheme.typography.bodySmall)
                    }
                    if (valid && begin != null && size != null) Text("${displayUnits(begin, 3)}–${displayUnits(begin + size, 3)} 秒",
                        style = MaterialTheme.typography.titleMedium)
                    val last = duration?.let { (it - (size ?: 1L)).coerceAtLeast(0) }
                    if (last != null && last > 0L) Slider(
                        value = ((begin ?: 0L).toDouble() / last).toFloat().coerceIn(0f, 1f),
                        onValueChange = { start = displayUnits((last.toDouble() * it).roundToLong(), 3) },
                        modifier = Modifier.semantics { contentDescription = "调整预览起点" })
                }
            }
            val fields: @Composable () -> Unit = {
            val keyboard = KeyboardOptions(keyboardType = KeyboardType.Decimal)
            OutlinedTextField(start, { start = it }, label = { Text("开始位置（秒）") }, isError = begin == null || begin >= limit,
                supportingText = { Text(if (begin == null) "请输入非负秒数，最多三位小数" else if (begin >= limit) "开始位置须早于片尾" else duration?.let { "源片共 ${displayUnits(it, 3)} 秒" }.orEmpty()) }, singleLine = true, keyboardOptions = keyboard)
            OutlinedTextField(length, { length = it }, label = { Text("片段时长（秒）") }, singleLine = true, keyboardOptions = keyboard,
                isError = size == null || size <= 0 || (begin != null && begin < limit && !valid),
                supportingText = { if (size == null || size <= 0) Text("请输入大于 0 的秒数，最多三位小数")
                    else if (begin != null && begin < limit && !valid) Text("片段结束位置超出源片时长") })
            if (targetSize) {
                var explain by rememberSaveable { mutableStateOf(false) }
                TextButton(onClick = { explain = !explain }) { Text(if (explain) "收起说明" else "预览如何计算码率？") }
                if (explain) Text("使用按整片目标大小计算的视频码率。", style = MaterialTheme.typography.bodySmall)
            }
            }
            if (wide) Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) { preview() }
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) { fields() }
            } else Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                preview()
                fields()
            }
        }
    }, confirmButton = { Button(enabled = valid, onClick = {
        if (valid && begin != null && size != null) submit(PreviewRange(begin, size))
    }) { Text("生成预览") } }, dismissButton = { TextButton(onClick = dismiss) { Text("取消") } })
}
