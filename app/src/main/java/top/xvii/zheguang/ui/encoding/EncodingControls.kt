package top.xvii.zheguang.ui.encoding

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.Role
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/** 将当前选择和字段名同时显示，窄屏上菜单可滚动。 */
@Composable
internal fun Choice(label: String, value: String, options: List<Pair<String, () -> Unit>>, source: String? = null, selectedOption: String? = value, effective: String? = null) {
    var open by remember { mutableStateOf(false) }
    Box {
        SettingRow(label, value, source, effective) { open = true }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            options.forEach { (name, action) ->
                DropdownMenuItem(text = { Text(name) }, trailingIcon = { if (name == selectedOption) Text("✓", Modifier.clearAndSetSemantics { stateDescription = "已选中" }) }, onClick = { open = false; action() })
            }
        }
    }
}

/** 在弹窗中编辑数值或编码器参数；校验通过后才把改动提交到共享任务。 */
@Composable
internal fun ValueField(
    label: String, value: String, emptyLabel: String = "自动",
    valid: (String) -> Boolean = { true }, errorHint: String = "", hint: String = "", decimal: Boolean = false, integer: Boolean = false, source: String? = null, effective: String? = null, apply: (String) -> Unit
) {
    var open by rememberSaveable(label) { mutableStateOf(false) }
    var text by rememberSaveable(label) { mutableStateOf("") }
    SettingRow(label, value.ifBlank { emptyLabel }, source, effective) { text = value; open = true }
    if (open) StudioDialog(onDismissRequest = { open = false }, title = { Text(label) },
        text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (source != null && effective != null) Text("源片  $source    ·    生效值  $effective", style = MaterialTheme.typography.labelMedium)
            OutlinedTextField(value = text, onValueChange = { text = it }, singleLine = true,
                modifier = Modifier.fillMaxWidth(), label = { Text(if (emptyLabel == "自动") "设置值" else "目标值") }, isError = !valid(text.trim()),
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = if (decimal)
                    androidx.compose.ui.text.input.KeyboardType.Decimal else if (integer) androidx.compose.ui.text.input.KeyboardType.Number else androidx.compose.ui.text.input.KeyboardType.Text),
                supportingText = { if (!valid(text.trim())) Text(errorHint) else if (hint.isNotEmpty()) Text(hint) })
        } }, dismissButton = { TextButton(onClick = { open = false }) { Text("取消") } },
        confirmButton = { Button(enabled = valid(text.trim()), onClick = {
            open = false; apply(text.trim())
        }) { Text("应用") } })
}

@Composable
internal fun Section(label: String) {
    Text(label, Modifier.padding(top = 12.dp), style = MaterialTheme.typography.titleMedium)
}

/** 参数行以整行响应点击，字体放大时按阅读顺序垂直排列。 */
@Composable
internal fun SettingRow(label: String, value: String, source: String? = null, effective: String? = null, onClick: () -> Unit) {
    val modifier = Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick)
        .heightIn(min = 48.dp).padding(horizontal = 12.dp, vertical = 8.dp)
    if (source != null && effective != null) {
        if (LocalDensity.current.fontScale >= 1.35f) Column(modifier) {
            Text(label, style = MaterialTheme.typography.titleSmall)
            Text("源片  $source")
            Text("设置  $value")
            Text("生效值  $effective")
        } else CompareCells(label, source, value, effective, modifier)
        return
    }
    if (LocalDensity.current.fontScale >= 1.35f) {
        Column(modifier) {
            Text(label)
            source?.let { Text("源片  $it", color = MaterialTheme.colorScheme.onSurfaceVariant) }
            Text(if (source == null) value else "目标值  $value", fontWeight = FontWeight.Medium)
        }
    } else Row(modifier, verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        source?.let { Text(it, Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall) }
        Text(value, Modifier.weight(1.15f), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
        Text("›", Modifier.clearAndSetSemantics { }, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** 表头与可编辑行共用列宽；父容器提供行内边距。 */
@Composable
internal fun CompareCells(field: String, source: String, setting: String, effective: String,
    modifier: Modifier, header: Boolean = false) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf(field, source, setting, effective).forEachIndexed { index, cell ->
            Text(cell, Modifier.weight(if (index == 3) 1.2f else 1f),
                style = if (header) MaterialTheme.typography.labelSmall else MaterialTheme.typography.bodyMedium,
                color = if (header || index == 1) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                fontWeight = if (!header && index == 3) FontWeight.Medium else FontWeight.Normal)
        }
    }
}
